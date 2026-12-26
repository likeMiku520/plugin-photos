<script lang="ts" setup>
import { photosCoreApiClient, syncPhotoGroupAttachments } from "@/api";
import { useGroupSelection } from "@/composables/useGroupSelection";
import { QK_PHOTO_GROUPS } from "@/composables/useGroupsFetch";
import { QK_PHOTOS } from "@/composables/usePhotosFetch";
import type { PhotoGroupFormState, PhotoGroupSpecWithSettings } from "@/types";
import { Toast, VButton, VModal, VSpace } from "@halo-dev/components";
import { useMutation, useQueryClient } from "@tanstack/vue-query";
import { ref } from "vue";
import GroupForm from "./GroupForm.vue";

const emit = defineEmits<{
  (event: "close"): void;
}>();

const queryClient = useQueryClient();

const modal = ref<InstanceType<typeof VModal> | null>(null);

const { selectedGroup } = useGroupSelection();

const { mutate, isPending } = useMutation({
  mutationFn: async (data: PhotoGroupFormState) => {
    const spec: PhotoGroupSpecWithSettings = {
      displayName: data.displayName,
      priority: data.priority,
      defaultSort: data.defaultSort || "time_desc",
      attachmentGroupName: data.attachmentGroupName || "",
    };
    const created = await photosCoreApiClient.group.createPhotoGroup({
      photoGroup: {
        apiVersion: "core.halo.run/v1alpha1",
        kind: "PhotoGroup",
        metadata: {
          name: "",
          generateName: "photo-group-",
        },
        spec,
      },
    });
    if (data.attachmentGroupName) {
      try {
        await syncPhotoGroupAttachments(created.data.metadata.name);
      } catch {
        Toast.warning("分组已创建，但附件同步未完成，请重试保存");
      }
    }
    return created;
  },
  onSuccess(data) {
    Toast.success("创建分组成功");
    modal.value?.close();
    queryClient.invalidateQueries({ queryKey: [QK_PHOTO_GROUPS] });
    queryClient.invalidateQueries({ queryKey: [QK_PHOTOS] });
    selectedGroup.value = data.data.metadata.name;
  },
});

function onSubmit(data: PhotoGroupFormState) {
  mutate(data);
}
</script>

<template>
  <VModal :width="620" title="创建分组" ref="modal" @close="emit('close')">
    <GroupForm @submit="onSubmit" />
    <template #footer>
      <VSpace>
        <!-- @vue-ignore -->
        <VButton color="primary" :loading="isPending" @click="$formkit.submit('photo-group-form')">创建</VButton>
        <VButton @click="modal?.close()">关闭</VButton>
      </VSpace>
    </template>
  </VModal>
</template>
