<script lang="ts" setup>
import { photosConsoleApiClient, photosCoreApiClient } from "@/api";
import type { Photo } from "@/api/generated";
import { QK_PHOTO_GROUPS, useGroupsFetch } from "@/composables/useGroupsFetch";
import { QK_PHOTOS } from "@/composables/usePhotosFetch";
import { QK_PHOTO_TAGS } from "@/composables/usePhotoTags";
import {
  deriveExternalLinkName,
  EXTERNAL_LINK_LABEL,
  EXTERNAL_LINK_SELECTOR,
  invalidExternalLinkLines,
  parseExternalLinkInput,
  planExternalLinkSync,
} from "@/utils/externalLink";
import { Toast, VAlert, VButton, VModal, VSpace } from "@halo-dev/components";
import { useQueryClient } from "@tanstack/vue-query";
import { chunk } from "es-toolkit";
import { computed, ref, useTemplateRef, watch } from "vue";

const PAGE_SIZE = 240;

const props = defineProps<{
  defaultGroup?: string;
}>();

const emit = defineEmits<{
  (event: "close"): void;
}>();

const queryClient = useQueryClient();
const modal = useTemplateRef<InstanceType<typeof VModal>>("modal");

const { data: groups } = useGroupsFetch();

const groupName = ref(props.defaultGroup || "");
const urlText = ref("");
const existingPhotos = ref<Photo[]>([]);
const isLoadingLinks = ref(false);
const loadError = ref("");
const validationMessage = ref("");
const isSubmitting = ref(false);
let loadVersion = 0;

const groupOptions = computed(() => [
  { label: "未分组", value: "" },
  ...(groups.value?.map((g) => ({
    label: g.spec.displayName || g.metadata?.name,
    value: g.metadata?.name,
  })) || []),
]);

async function fetchExternalLinks(group: string): Promise<Photo[]> {
  const result: Photo[] = [];
  let page = 1;
  while (page <= 100) {
    const { data } = await photosConsoleApiClient.photo.listPhotos({
      page,
      size: PAGE_SIZE,
      labelSelector: [EXTERNAL_LINK_SELECTOR],
      sort: "metadata.creationTimestamp,asc",
      ...(group ? { group } : { ungrouped: true }),
    });
    const items = data.items || [];
    result.push(...items);
    if (!items.length || result.length >= (data.total || 0)) break;
    page++;
  }
  return result;
}

async function loadLinks() {
  const version = ++loadVersion;
  isLoadingLinks.value = true;
  loadError.value = "";
  validationMessage.value = "";
  existingPhotos.value = [];
  urlText.value = "";
  try {
    const photos = await fetchExternalLinks(groupName.value || "");
    if (version !== loadVersion) return;
    existingPhotos.value = photos;
    urlText.value = photos
      .map((photo) => photo.spec?.url || "")
      .filter(Boolean)
      .join("\n");
  } catch {
    if (version !== loadVersion) return;
    loadError.value = "当前分组的外链列表读取失败，请重试。";
    Toast.error(loadError.value);
  } finally {
    if (version === loadVersion) isLoadingLinks.value = false;
  }
}

watch(
  groupName,
  () => {
    void loadLinks();
  },
  { immediate: true },
);

watch(urlText, () => {
  validationMessage.value = "";
});

async function onSubmit() {
  const invalidLines = invalidExternalLinkLines(urlText.value);
  if (invalidLines.length) {
    validationMessage.value = `第 ${invalidLines.join("、")} 行不是有效的 http(s) 图片链接`;
    Toast.warning("请先修正无效的图片链接");
    return;
  }

  const urls = parseExternalLinkInput(urlText.value);
  if (!urls.length && !existingPhotos.value.length) {
    Toast.warning("请输入至少一个图片链接");
    return;
  }

  isSubmitting.value = true;
  try {
    const { removed, added } = planExternalLinkSync(existingPhotos.value, urls);

    for (const chunkItem of chunk(removed, 5)) {
      await Promise.all(
        chunkItem.map((photo) =>
          photosConsoleApiClient.photo.deletePhoto({
            name: photo.metadata.name,
            withAttachment: false,
          }),
        ),
      );
    }

    for (const chunkItem of chunk(added, 5)) {
      await Promise.all(
        chunkItem.map((url) => {
          const photo: Photo = {
            metadata: {
              name: "",
              generateName: "photo-",
              labels: { [EXTERNAL_LINK_LABEL]: "true" },
            },
            spec: {
              url,
              displayName: deriveExternalLinkName(url),
              groupName: groupName.value || undefined,
              priority: 0,
            },
            kind: "Photo",
            apiVersion: "core.halo.run/v1alpha1",
          };
          return photosCoreApiClient.photo.createPhoto({ photo });
        }),
      );
    }

    await Promise.all([
      queryClient.invalidateQueries({ queryKey: [QK_PHOTOS] }),
      queryClient.invalidateQueries({ queryKey: [QK_PHOTO_GROUPS] }),
      queryClient.invalidateQueries({ queryKey: [QK_PHOTO_TAGS] }),
    ]);

    if (!removed.length && !added.length) {
      Toast.success("外链列表没有变化");
    } else {
      Toast.success(`外链已保存：新增 ${added.length} 条，移除 ${removed.length} 条`);
    }
    modal.value?.close();
  } catch {
    Toast.error("保存外链失败，请重试。");
    await loadLinks();
  } finally {
    isSubmitting.value = false;
  }
}
</script>

<template>
  <VModal title="导入外链" ref="modal" :centered="false" :width="600" @close="emit('close')">
    <div class=":uno: flex flex-col gap-4">
      <FormKit
        v-model="groupName"
        label="分组"
        type="select"
        :options="groupOptions"
        :disabled="isLoadingLinks || isSubmitting"
      />
      <div class=":uno: text-sm text-foreground-muted">
        每行一个图片链接（http:// 或
        https://），图片不会下载到服务器。保存后再次打开这里，会载入当前分组已保存的外链；删掉某一行再保存，会从相册移除对应图片。以
        # 开头的行会被忽略。
      </div>
      <VAlert v-if="loadError" title="外链列表读取失败" :description="loadError" color="warning" :closable="false">
        <template #actions>
          <VButton size="sm" @click="loadLinks">重试</VButton>
        </template>
      </VAlert>
      <p v-else-if="isLoadingLinks" class=":uno: text-sm text-foreground-muted">正在读取当前分组的外链...</p>
      <p v-else-if="existingPhotos.length" class=":uno: text-sm text-foreground-muted">
        当前分组已有 {{ existingPhotos.length }} 条外链。
      </p>
      <FormKit
        v-model="urlText"
        label="链接列表"
        type="textarea"
        :rows="10"
        :disabled="isLoadingLinks || !!loadError"
        placeholder="每行一个图片链接地址"
      />
      <p v-if="validationMessage" class=":uno: text-sm text-red-500">{{ validationMessage }}</p>
    </div>

    <template #footer>
      <VSpace>
        <VButton color="primary" :loading="isSubmitting" :disabled="isLoadingLinks || !!loadError" @click="onSubmit">
          保存
        </VButton>
        <VButton @click="modal?.close()">取消</VButton>
      </VSpace>
    </template>
  </VModal>
</template>
