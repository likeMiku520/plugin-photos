package run.halo.photos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Sort;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.attachment.Attachment;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.photos.service.PhotoService;

class PhotoAttachmentSyncServiceTest {

    private final ReactiveExtensionClient client = mock(ReactiveExtensionClient.class);
    private final PhotoService photoService = mock(PhotoService.class);

    private PhotoAttachmentSyncService service;

    @BeforeEach
    void setUp() {
        service = new PhotoAttachmentSyncService(client, photoService);
    }

    @Test
    void shouldCreateMarkedPhotoForNewImageAttachment() {
        when(client.fetch(PhotoGroup.class, "gallery"))
            .thenReturn(Mono.just(group("gallery", "attachment-group-a")));
        when(client.listAll(eq(Attachment.class), any(ListOptions.class), eq(Sort.unsorted())))
            .thenReturn(Flux.just(attachment("attachment-1", "attachment-group-a")));
        when(client.listAll(eq(Photo.class), any(ListOptions.class), eq(Sort.unsorted())))
            .thenReturn(Flux.empty());
        when(client.create(any(Photo.class))).thenAnswer(invocation -> {
            Photo created = invocation.getArgument(0);
            created.getMetadata().setName("photo-new");
            return Mono.just(created);
        });
        when(photoService.reextractExif(anyString())).thenReturn(Mono.just(new Photo()));

        var result = service.syncGroup("gallery").block();

        assertThat(result).isEqualTo(1);
        var captor = ArgumentCaptor.forClass(Photo.class);
        verify(client).create(captor.capture());
        var created = captor.getValue();
        assertThat(created.getSpec().getGroupName()).isEqualTo("gallery");
        assertThat(created.getSpec().getDisplayName()).isEqualTo("新图片.png");
        assertThat(created.getSpec().getUrl()).isEqualTo("/upload/新图片.png");
        assertThat(created.getSpec().getCover()).isEqualTo("/upload/新图片.png?width=800");
        assertThat(created.getMetadata().getAnnotations())
            .containsEntry(PhotoAttachmentSyncService.SOURCE_ATTACHMENT_ANNOTATION,
                "attachment-1")
            .containsEntry(PhotoAttachmentSyncService.SOURCE_GROUP_ANNOTATION,
                "attachment-group-a");
        verify(photoService).reextractExif("photo-new");
    }

    @Test
    void shouldKeepExistingPhotoWithSameUrlAndCreateNoDuplicate() {
        var existing = new Photo();
        existing.setMetadata(metadata("manual-photo"));
        var spec = new Photo.PhotoSpec();
        spec.setDisplayName("新图片.png");
        spec.setUrl("/upload/新图片.png");
        spec.setGroupName("gallery");
        existing.setSpec(spec);

        when(client.fetch(PhotoGroup.class, "gallery"))
            .thenReturn(Mono.just(group("gallery", "attachment-group-a")));
        when(client.listAll(eq(Attachment.class), any(ListOptions.class), eq(Sort.unsorted())))
            .thenReturn(Flux.just(attachment("attachment-1", "attachment-group-a")));
        when(client.listAll(eq(Photo.class), any(ListOptions.class), eq(Sort.unsorted())))
            .thenReturn(Flux.just(existing));

        var result = service.syncGroup("gallery").block();

        assertThat(result).isEqualTo(1);
        verify(client, never()).create(any(Photo.class));
        verify(client, never()).update(any(Photo.class));
        verify(client, never()).delete(any(Photo.class));
    }

    @Test
    void shouldDeleteMarkedPhotoWhenItsAttachmentIsGone() {
        var orphan = new Photo();
        orphan.setMetadata(metadata("synced-photo"));
        orphan.getMetadata().setAnnotations(Map.of(
            PhotoAttachmentSyncService.SOURCE_ATTACHMENT_ANNOTATION, "attachment-gone",
            PhotoAttachmentSyncService.SOURCE_GROUP_ANNOTATION, "attachment-group-a"
        ));
        var spec = new Photo.PhotoSpec();
        spec.setDisplayName("旧图片.png");
        spec.setUrl("/upload/旧图片.png");
        spec.setGroupName("gallery");
        orphan.setSpec(spec);

        when(client.fetch(PhotoGroup.class, "gallery"))
            .thenReturn(Mono.just(group("gallery", "attachment-group-a")));
        var deletedAttachment = attachment("attachment-gone", "attachment-group-a");
        deletedAttachment.getMetadata().setDeletionTimestamp(Instant.parse("2026-05-02T00:00:00Z"));
        when(client.listAll(eq(Attachment.class), any(ListOptions.class), eq(Sort.unsorted())))
            .thenReturn(Flux.just(deletedAttachment));
        when(client.listAll(eq(Photo.class), any(ListOptions.class), eq(Sort.unsorted())))
            .thenReturn(Flux.just(orphan));
        when(client.delete(any(Photo.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var result = service.syncGroup("gallery").block();

        assertThat(result).isZero();
        verify(client).delete(orphan);
    }

    private static PhotoGroup group(String name, String attachmentGroupName) {
        var group = new PhotoGroup();
        group.setMetadata(metadata(name));
        var spec = new PhotoGroup.PhotoGroupSpec();
        spec.setDisplayName("图库分组");
        spec.setAttachmentGroupName(attachmentGroupName);
        group.setSpec(spec);
        return group;
    }

    private static Attachment attachment(String name, String groupName) {
        var attachment = new Attachment();
        attachment.setMetadata(metadata(name));
        var spec = new Attachment.AttachmentSpec();
        spec.setGroupName(groupName);
        spec.setDisplayName("新图片.png");
        spec.setMediaType("image/png");
        attachment.setSpec(spec);
        var status = new Attachment.AttachmentStatus();
        status.setPermalink("/upload/新图片.png");
        status.setThumbnails(Map.of("M", "/upload/新图片.png?width=800"));
        attachment.setStatus(status);
        return attachment;
    }

    private static Metadata metadata(String name) {
        var metadata = new Metadata();
        metadata.setName(name);
        metadata.setCreationTimestamp(Instant.parse("2026-05-01T00:00:00Z"));
        return metadata;
    }
}
