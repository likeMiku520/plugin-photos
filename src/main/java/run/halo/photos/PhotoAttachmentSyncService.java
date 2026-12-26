package run.halo.photos;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.attachment.Attachment;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.photos.service.PhotoService;

/**
 * Synchronizes image attachments from an attachment group into a bound photo group.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PhotoAttachmentSyncService {

    public static final String SOURCE_ATTACHMENT_ANNOTATION =
        "photos.halo.run/attachment-source";
    public static final String SOURCE_GROUP_ANNOTATION =
        "photos.halo.run/attachment-group";

    private static final Duration SYNC_DELAY = Duration.ofMillis(400);

    private final ReactiveExtensionClient client;
    private final PhotoService photoService;

    private final AtomicBoolean queued = new AtomicBoolean(false);
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final Map<String, Mono<Integer>> inFlight = new ConcurrentHashMap<>();
    private volatile Disposable pending;

    /**
     * Reconciles one photo group with its bound attachment group.
     *
     * @param photoGroupName the photo group name
     * @return number of image attachments in the bound attachment group
     */
    public Mono<Integer> syncGroup(String photoGroupName) {
        return Mono.defer(() -> {
            var running = inFlight.get(photoGroupName);
            if (running != null) {
                return running;
            }
            var sync = doSyncGroup(photoGroupName).cache();
            var existing = inFlight.putIfAbsent(photoGroupName, sync);
            if (existing != null) {
                return existing;
            }
            return sync.doFinally(signal -> inFlight.remove(photoGroupName, sync));
        });
    }

    private Mono<Integer> doSyncGroup(String photoGroupName) {
        return client.fetch(PhotoGroup.class, photoGroupName)
            .flatMap(group -> {
                var spec = group.getSpec();
                if (spec == null || StringUtils.isBlank(spec.getAttachmentGroupName())) {
                    return Mono.just(0);
                }
                String attachmentGroupName = spec.getAttachmentGroupName().trim();
                return listAttachments(attachmentGroupName)
                    .collectList()
                    .flatMap(attachments -> listPhotos(photoGroupName)
                        .collectList()
                        .flatMap(photos -> synchronize(photoGroupName, attachmentGroupName,
                            attachments, photos)));
            })
            .defaultIfEmpty(0);
    }

    /**
     * Reconciles every photo group that has an attachment group binding.
     *
     * @return completion signal
     */
    public Mono<Void> syncAllBoundGroups() {
        return client.listAll(PhotoGroup.class, new ListOptions(), Sort.unsorted())
            .filter(group -> group.getSpec() != null
                && StringUtils.isNotBlank(group.getSpec().getAttachmentGroupName()))
            .concatMap(group -> syncGroup(group.getMetadata().getName())
                .doOnError(error -> log.warn("Failed to sync attachment group for {}: {}",
                    group.getMetadata().getName(), error.getMessage()))
                .onErrorReturn(0))
            .then();
    }

    /**
     * Requests a debounced reconciliation of all bound photo groups.
     */
    public void requestSyncAll() {
        dirty.set(true);
        if (!queued.compareAndSet(false, true)) {
            return;
        }
        pending = Mono.delay(SYNC_DELAY)
            .flatMap(ignored -> {
                dirty.set(false);
                return syncAllBoundGroups();
            })
            .doFinally(signal -> {
                queued.set(false);
                if (dirty.get()) {
                    requestSyncAll();
                }
            })
            .subscribe(ignored -> {
            }, error -> log.warn("Attachment gallery sync failed: {}", error.getMessage()));
    }

    /**
     * Stops a pending debounced reconciliation.
     */
    public void stop() {
        dirty.set(false);
        queued.set(false);
        Disposable task = pending;
        if (task != null && !task.isDisposed()) {
            task.dispose();
        }
        pending = null;
    }

    private Mono<Integer> synchronize(String photoGroupName, String attachmentGroupName,
        List<Attachment> attachments, List<Photo> existing) {
        Set<String> expectedSources = attachments.stream()
            .map(attachment -> attachment.getMetadata().getName())
            .collect(Collectors.toSet());
        Mono<Void> upserts = Flux.fromIterable(attachments)
            .concatMap(attachment -> upsertPhoto(photoGroupName, attachmentGroupName,
                attachment, existing))
            .then();
        Mono<Void> cleanup = Flux.fromIterable(existing)
            .filter(photo -> !photo.isDeleted())
            .filter(photo -> attachmentGroupName.equals(
                annotation(photo, SOURCE_GROUP_ANNOTATION)))
            .filter(photo -> {
                String source = annotation(photo, SOURCE_ATTACHMENT_ANNOTATION);
                return source != null && !expectedSources.contains(source);
            })
            .concatMap(client::delete)
            .then();
        return upserts.then(cleanup).thenReturn(attachments.size());
    }

    private Mono<Void> upsertPhoto(String photoGroupName, String attachmentGroupName,
        Attachment attachment, List<Photo> existing) {
        String sourceName = attachment.getMetadata().getName();
        Photo synced = existing.stream()
            .filter(photo -> sourceName.equals(
                annotation(photo, SOURCE_ATTACHMENT_ANNOTATION)))
            .findFirst()
            .orElse(null);
        if (synced != null) {
            return updateSyncedPhoto(synced, attachment, attachmentGroupName);
        }
        String url = attachment.getStatus().getPermalink();
        boolean existingByUrl = existing.stream()
            .anyMatch(photo -> photo.getSpec() != null
                && StringUtils.equals(photo.getSpec().getUrl(), url));
        if (existingByUrl) {
            return Mono.empty();
        }
        return createSyncedPhoto(photoGroupName, attachmentGroupName, attachment);
    }

    private Mono<Void> updateSyncedPhoto(Photo photo, Attachment attachment,
        String attachmentGroupName) {
        var spec = photo.getSpec();
        var attachmentSpec = attachment.getSpec();
        boolean changed = false;
        String displayName = StringUtils.defaultIfBlank(attachmentSpec.getDisplayName(),
            attachment.getMetadata().getName());
        if (!Objects.equals(spec.getDisplayName(), displayName)) {
            spec.setDisplayName(displayName);
            changed = true;
        }
        String url = attachment.getStatus().getPermalink();
        boolean urlChanged = !Objects.equals(spec.getUrl(), url);
        if (urlChanged) {
            spec.setUrl(url);
            changed = true;
            if (photo.getExif() != null) {
                photo.getExif().setImageWidth(null);
                photo.getExif().setImageHeight(null);
            }
        }
        String cover = coverUrl(attachment);
        if (cover != null && !Objects.equals(spec.getCover(), cover)) {
            spec.setCover(cover);
            changed = true;
        }
        var annotations = photo.getMetadata().getAnnotations();
        if (annotations == null) {
            annotations = new HashMap<>();
            photo.getMetadata().setAnnotations(annotations);
        }
        if (!Objects.equals(annotations.get(SOURCE_ATTACHMENT_ANNOTATION),
            attachment.getMetadata().getName())) {
            annotations.put(SOURCE_ATTACHMENT_ANNOTATION, attachment.getMetadata().getName());
            changed = true;
        }
        if (!Objects.equals(annotations.get(SOURCE_GROUP_ANNOTATION), attachmentGroupName)) {
            annotations.put(SOURCE_GROUP_ANNOTATION, attachmentGroupName);
            changed = true;
        }
        Mono<Photo> saved = changed ? client.update(photo) : Mono.just(photo);
        return saved.flatMap(updated -> needsDimensions(updated)
            || urlChanged ? photoService.reextractExif(updated.getMetadata().getName())
            : Mono.just(updated))
            .then();
    }

    private Mono<Void> createSyncedPhoto(String photoGroupName, String attachmentGroupName,
        Attachment attachment) {
        var metadata = new Metadata();
        metadata.setGenerateName("photo-");
        var annotations = new HashMap<String, String>();
        annotations.put(SOURCE_ATTACHMENT_ANNOTATION, attachment.getMetadata().getName());
        annotations.put(SOURCE_GROUP_ANNOTATION, attachmentGroupName);
        metadata.setAnnotations(annotations);

        var spec = new Photo.PhotoSpec();
        spec.setDisplayName(StringUtils.defaultIfBlank(attachment.getSpec().getDisplayName(),
            attachment.getMetadata().getName()));
        spec.setUrl(attachment.getStatus().getPermalink());
        spec.setGroupName(photoGroupName);
        String cover = coverUrl(attachment);
        if (cover != null) {
            spec.setCover(cover);
        }
        var photo = new Photo();
        photo.setMetadata(metadata);
        photo.setSpec(spec);
        return client.create(photo)
            .flatMap(created -> photoService.reextractExif(created.getMetadata().getName()))
            .then();
    }

    private Flux<Attachment> listAttachments(String attachmentGroupName) {
        return client.listAll(Attachment.class, new ListOptions(), Sort.unsorted())
            .filter(attachment -> attachment.getMetadata() == null
                || attachment.getMetadata().getDeletionTimestamp() == null)
            .filter(attachment -> attachment.getSpec() != null
                && attachmentGroupName.equals(attachment.getSpec().getGroupName()))
            .filter(attachment -> attachment.getStatus() != null
                && StringUtils.isNotBlank(attachment.getStatus().getPermalink()))
            .filter(PhotoAttachmentSyncService::isImage);
    }

    private Flux<Photo> listPhotos(String photoGroupName) {
        var options = ListOptions.builder()
            .andQuery(run.halo.app.extension.index.query.Queries.equal(
                "spec.groupName", photoGroupName))
            .build();
        return client.listAll(Photo.class, options, Sort.unsorted())
            .filter(photo -> !photo.isDeleted());
    }

    private static boolean isImage(Attachment attachment) {
        if (attachment.getSpec() == null) {
            return false;
        }
        String mediaType = attachment.getSpec().getMediaType();
        return StringUtils.startsWithIgnoreCase(mediaType, "image/");
    }

    private static boolean needsDimensions(Photo photo) {
        return photo.getExif() == null
            || photo.getExif().getImageWidth() == null
            || photo.getExif().getImageHeight() == null;
    }

    private static String annotation(Photo photo, String key) {
        var metadata = photo.getMetadata();
        if (metadata == null || metadata.getAnnotations() == null) {
            return null;
        }
        return metadata.getAnnotations().get(key);
    }

    private static String coverUrl(Attachment attachment) {
        if (attachment.getStatus() == null || attachment.getStatus().getThumbnails() == null) {
            return null;
        }
        var thumbnails = attachment.getStatus().getThumbnails();
        for (String key : List.of("M", "L", "S", "XL")) {
            String url = thumbnails.get(key);
            if (StringUtils.isNotBlank(url)) {
                return url;
            }
        }
        return null;
    }
}
