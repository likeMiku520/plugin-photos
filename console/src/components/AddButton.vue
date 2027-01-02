<script lang="ts" setup>
import { photosConsoleApiClient, photosCoreApiClient } from "@/api";
import type { Photo } from "@/api/generated";
import { QK_PHOTO_GROUPS } from "@/composables/useGroupsFetch";
import { QK_PHOTOS } from "@/composables/usePhotosFetch";
import { attachmentDisplayName, findAttachmentNameConflicts } from "@/utils/attachmentImport";
import {
  IconAddCircle,
  Toast,
  VButton,
  VDropdown,
  VDropdownItem,
  VModal,
  VSpace,
} from "@halo-dev/components";
import { utils, type AttachmentLike, type AttachmentSimple } from "@halo-dev/ui-shared";
import { useQueryClient } from "@tanstack/vue-query";
import { chunk } from "es-toolkit";
import { defineAsyncComponent, ref } from "vue";
import PhotoCreationModal from "./PhotoCreationModal.vue";

const PhotoUploadModal = defineAsyncComponent(() => import("@/components/PhotoUploadModal.vue"));
const ExternalLinkImportModal = defineAsyncComponent(() => import("@/components/ExternalLinkImportModal.vue"));

const props = defineProps<{
  defaultGroup?: string;
}>();

const queryClient = useQueryClient();

type ConflictChoice = "keep-both" | "overwrite";
type ImageDimensions = { width: number; height: number };

const uploadModalVisible = ref(false);

function onUploadModalClose() {
  uploadModalVisible.value = false;
  queryClient.invalidateQueries({ queryKey: [QK_PHOTO_GROUPS] });
  queryClient.invalidateQueries({ queryKey: [QK_PHOTOS] });
}

const photoCreationModalVisible = ref(false);

const attachmentModalVisible = ref(false);
const externalLinkImportModalVisible = ref(false);
const conflictModalVisible = ref(false);
const conflictBusy = ref<ConflictChoice | "">("");
const conflictNames = ref<string[]>([]);
const pendingAttachmentItems = ref<AttachmentSimple[]>([]);
const pendingExistingPhotos = ref<Photo[]>([]);

async function fetchDestinationPhotos() {
  const photos: Photo[] = [];
  for (let page = 1; ; page++) {
    const { data } = await photosConsoleApiClient.photo.listPhotos({
      page,
      size: 500,
      ...(props.defaultGroup ? { group: props.defaultGroup } : { ungrouped: true }),
    });
    photos.push(...(data.items || []));
    if (!data.hasNext) {
      break;
    }
  }
  return photos;
}

function loadImageDimensions(url: string): Promise<ImageDimensions | undefined> {
  return new Promise((resolve) => {
    const image = new Image();
    image.onload = () => resolve({ width: image.naturalWidth, height: image.naturalHeight });
    image.onerror = () => resolve(undefined);
    image.src = url;
  });
}

async function prepareItems(items: AttachmentSimple[]) {
  const prepared: Array<{ item: AttachmentSimple; dimensions?: ImageDimensions }> = [];
  for (const batch of chunk(items, 5)) {
    prepared.push(...await Promise.all(batch.map(async (item) => ({
      item,
      dimensions: await loadImageDimensions(item.url),
    }))));
  }
  return prepared;
}

function photoDimensions(dimensions?: ImageDimensions) {
  if (!dimensions?.width || !dimensions?.height) {
    return undefined;
  }
  return { imageWidth: dimensions.width, imageHeight: dimensions.height };
}

async function applyAttachmentItems(
  items: AttachmentSimple[],
  existingPhotos: Photo[],
  choice: ConflictChoice,
) {
  const prepared = await prepareItems(items);
  const existingByName = new Map<string, Photo>();
  for (const photo of existingPhotos) {
    const name = photo.spec?.displayName?.trim();
    if (name && !existingByName.has(name)) {
      existingByName.set(name, photo);
    }
  }
  let created = 0;
  let overwritten = 0;
  for (const batch of chunk(prepared, 5)) {
    await Promise.all(batch.map(async ({ item, dimensions }) => {
      const displayName = attachmentDisplayName(item);
      const existing = choice === "overwrite" ? existingByName.get(displayName) : undefined;
      const cover = utils.attachment.getThumbnailUrl(item.url, "M");
      if (existing) {
        await photosCoreApiClient.photo.updatePhoto({
          name: existing.metadata.name,
          photo: {
            ...existing,
            spec: {
              ...existing.spec,
              url: item.url,
              displayName,
              ...(cover ? { cover } : {}),
            },
            exif: {
              ...(existing.exif || {}),
              ...(photoDimensions(dimensions) || {}),
            },
          },
        });
        overwritten++;
        return;
      }
      const exif = photoDimensions(dimensions);
      await photosCoreApiClient.photo.createPhoto({
        photo: {
          metadata: {
            name: "",
            generateName: "photo-",
          },
          spec: {
            url: item.url,
            displayName,
            groupName: props.defaultGroup,
            ...(cover ? { cover } : {}),
          },
          ...(exif ? { exif } : {}),
          kind: "Photo",
          apiVersion: "core.halo.run/v1alpha1",
        },
      });
      created++;
    }));
  }
  Toast.success(
    overwritten > 0
      ? `新建 ${created} 张，覆盖 ${overwritten} 张同名图片`
      : `新建成功，一共创建了 ${created} 张图片`,
  );
  queryClient.invalidateQueries({ queryKey: [QK_PHOTOS] });
  queryClient.invalidateQueries({ queryKey: [QK_PHOTO_GROUPS] });
}

const onAttachmentsSelect = async (attachments: AttachmentLike[]) => {
  const items = attachments
    .map((attachment) => utils.attachment.convertToSimple(attachment))
    .filter(Boolean) as AttachmentSimple[];

  if (items.length === 0) {
    Toast.warning("请选择至少一张图片");
    return;
  }

  const existingPhotos = await fetchDestinationPhotos();
  const conflicts = findAttachmentNameConflicts(items, existingPhotos);
  if (conflicts.length > 0) {
    pendingAttachmentItems.value = items;
    pendingExistingPhotos.value = existingPhotos;
    conflictNames.value = Array.from(new Set(conflicts.map((conflict) => conflict.name)));
    conflictModalVisible.value = true;
    attachmentModalVisible.value = false;
    return;
  }

  await applyAttachmentItems(items, existingPhotos, "keep-both");
  attachmentModalVisible.value = false;
};

async function resolveAttachmentConflict(choice: ConflictChoice) {
  conflictBusy.value = choice;
  try {
    await applyAttachmentItems(pendingAttachmentItems.value, pendingExistingPhotos.value, choice);
    conflictModalVisible.value = false;
    pendingAttachmentItems.value = [];
    pendingExistingPhotos.value = [];
    conflictNames.value = [];
  } finally {
    conflictBusy.value = "";
  }
}

function cancelAttachmentConflict() {
  conflictModalVisible.value = false;
  pendingAttachmentItems.value = [];
  pendingExistingPhotos.value = [];
  conflictNames.value = [];
}
</script>
<template>
  <VDropdown v-if="utils.permission.has(['plugin:photos:manage'])" placement="bottom-end" :distance="4">
    <VButton color="primary">
      <template #icon>
        <IconAddCircle />
      </template>
      新增
    </VButton>
    <template #popper>
      <VDropdownItem @click="uploadModalVisible = true">直接上传</VDropdownItem>
      <VDropdownItem @click="photoCreationModalVisible = true">手动添加</VDropdownItem>
      <VDropdownItem @click="attachmentModalVisible = true">从附件库选择</VDropdownItem>
      <VDropdownItem @click="externalLinkImportModalVisible = true">导入外链</VDropdownItem>
    </template>
  </VDropdown>

  <PhotoUploadModal v-if="uploadModalVisible" :default-group="defaultGroup" @close="onUploadModalClose" />

  <PhotoCreationModal
    v-if="photoCreationModalVisible"
    :default-group="defaultGroup"
    @close="photoCreationModalVisible = false"
  />

  <AttachmentSelectorModal
    v-if="attachmentModalVisible"
    @close="attachmentModalVisible = false"
    :accepts="['image/*']"
    @select="onAttachmentsSelect"
  />

  <VModal
    v-if="conflictModalVisible"
    :width="520"
    title="发现同名图片"
    @close="cancelAttachmentConflict"
  >
    <p class=":uno: text-sm text-foreground">
      以下文件名在当前分组中已存在：
    </p>
    <ul class=":uno: text-sm text-foreground-muted mt-2 max-h-40 break-all overflow-auto">
      <li v-for="name in conflictNames" :key="name">{{ name }}</li>
    </ul>
    <p class=":uno: text-sm text-foreground-muted mt-3">
      同时存在会保留已有图片并新增一份；覆盖已有会更新已有图片的链接和尺寸。
    </p>
    <template #footer>
      <VSpace>
        <VButton
          color="primary"
          :loading="conflictBusy === 'keep-both'"
          :disabled="!!conflictBusy"
          @click="resolveAttachmentConflict('keep-both')"
        >
          同时存在
        </VButton>
        <VButton
          :loading="conflictBusy === 'overwrite'"
          :disabled="!!conflictBusy"
          @click="resolveAttachmentConflict('overwrite')"
        >
          覆盖已有
        </VButton>
        <VButton :disabled="!!conflictBusy" @click="cancelAttachmentConflict">取消</VButton>
      </VSpace>
    </template>
  </VModal>

  <ExternalLinkImportModal
    v-if="externalLinkImportModalVisible"
    :default-group="defaultGroup"
    @close="externalLinkImportModalVisible = false"
  />
</template>
