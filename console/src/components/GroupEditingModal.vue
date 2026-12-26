<script lang="ts" setup>
import { photosCoreApiClient, syncPhotoGroupAttachments } from "@/api";
import type { PhotoGroup } from "@/api/generated";
import { QK_PHOTO_GROUPS } from "@/composables/useGroupsFetch";
import { QK_PHOTOS } from "@/composables/usePhotosFetch";
import type { PhotoGroupFormState, PhotoGroupSpecWithSettings } from "@/types";
import { Toast, VButton, VModal, VSpace } from "@halo-dev/components";
import { useMutation, useQueryClient } from "@tanstack/vue-query";
import { computed, useTemplateRef } from "vue";
import GroupForm from "./GroupForm.vue";

const props = withDefaults(
  defineProps<{
    group: PhotoGroup;
  }>(),
  {},
);

const emit = defineEmits<{
  (event: "close"): void;
}>();

const queryClient = useQueryClient();

const modal = useTemplateRef<InstanceType<typeof VModal> | null>("modal");
const groupSettings = computed(
  () => props.group.spec as PhotoGroupSpecWithSettings,
);

const { isPending, mutate } = useMutation({
  mutationFn: async (data: PhotoGroupFormState) => {
    const name = props.group.metadata.name;
    await photosCoreApiClient.group.patchPhotoGroup({
      name,
      jsonPatchInner: [
        { op: "add", path: "/spec/displayName", value: data.displayName },
        { op: "add", path: "/spec/priority", value: data.priority },
        { op: "add", path: "/spec/defaultSort", value: data.defaultSort || "time_desc" },
        { op: "add", path: "/spec/attachmentGroupName", value: data.attachmentGroupName || "" },
        { op: "add", path: "/metadata/annotations", value: data.annotations },
      ],
    });
    if (data.attachmentGroupName) {
      try {
        await syncPhotoGroupAttachments(name);
      } catch {
        Toast.warning("分组已保存，但附件同步未完成，请重试保存");
      }
    }
  },
  onSuccess() {
    Toast.success("保存分组成功");
    modal.value?.close();
    queryClient.invalidateQueries({ queryKey: [QK_PHOTO_GROUPS] });
    queryClient.invalidateQueries({ queryKey: [QK_PHOTOS] });
  },
});

function onSubmit(data: PhotoGroupFormState) {
  mutate(data);
}
</script>
<template>
  <VModal ref="modal" :width="620" title="编辑分组" @close="emit('close')">
    <GroupForm
      :formState="{
        name: group.metadata.name,
        displayName: group.spec.displayName,
        priority: group.spec.priority ?? 0,
        defaultSort: groupSettings.defaultSort || 'time_desc',
        attachmentGroupName: groupSettings.attachmentGroupName || '',
        annotations: group.metadata.annotations || {},
      }"
      @submit="onSubmit"
    />
    <template #footer>
      <VSpace>
        <!-- @vue-ignore -->
        <VButton :loading="isPending" color="primary" @click="$formkit.submit('photo-group-form')"> 保存 </VButton>
        <VButton @click="modal?.close()">取消</VButton>
      </VSpace>
    </template>
  </VModal>
</template>
