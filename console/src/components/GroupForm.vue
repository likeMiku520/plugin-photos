<script lang="ts" setup>
import { attachmentGroupApi } from "@/api";
import type { PhotoGroupFormState } from "@/types";
import { nextTick, onMounted, ref } from "vue";

withDefaults(
  defineProps<{
    formState?: PhotoGroupFormState;
  }>(),
  {
    formState: undefined,
  },
);

const emit = defineEmits<{
  (event: "submit", data: PhotoGroupFormState): void;
}>();

const annotationsForm = ref();
const attachmentGroupOptions = ref<Array<{ label: string; value: string }>>([
  { label: "不绑定", value: "" },
]);
type AttachmentGroupItem = {
  metadata: { name: string };
  spec?: { displayName?: string };
};

const defaultSortOptions = [
  { label: "按时间（最新在前）", value: "time_desc" },
  { label: "按时间（最早在前）", value: "time_asc" },
  { label: "按名称（升序）", value: "name_asc" },
  { label: "按名称（降序）", value: "name_desc" },
];
const formStackClass = "formkit-stack";

async function onSubmit(data: PhotoGroupFormState) {
  await annotationsForm.value?.handleSubmit();
  await nextTick();
  const { customAnnotations, annotations, customFormInvalid, specFormInvalid } = annotationsForm.value || {};
  if (customFormInvalid || specFormInvalid) {
    return;
  }

  emit("submit", {
    displayName: data.displayName,
    priority: data.priority,
    defaultSort: data.defaultSort || "time_desc",
    attachmentGroupName: data.attachmentGroupName || "",
    annotations: {
      ...annotations,
      ...customAnnotations,
    },
  });
}

onMounted(async () => {
  try {
    const { data } = await attachmentGroupApi.listGroup({ page: 1, size: 200 });
    const groups = ((data as { items?: AttachmentGroupItem[] }).items || [])
      .map((group: AttachmentGroupItem) => ({
        label: group.spec?.displayName || group.metadata.name,
        value: group.metadata.name,
      }))
      .sort((a: { label: string }, b: { label: string }) =>
        a.label.localeCompare(b.label, "zh-CN"));
    attachmentGroupOptions.value.push(...groups);
  } catch {
    // Keep the unbound option when the attachment group list cannot be loaded.
  }
});
</script>
<template>
  <FormKit id="photo-group-form" name="photo-group-form" type="form" @submit="onSubmit">
    <div class=":uno: gap-4 grid md:gap-6 md:grid-cols-4">
      <div class=":uno: md:col-span-1">
        <div class=":uno: top-0 sticky">
          <span class=":uno: text-base text-foreground font-medium"> 常规 </span>
        </div>
      </div>
      <div :class="[formStackClass, ':uno: divide-border divide-y md:col-span-3']">
        <FormKit v-if="formState?.name" label="名称" :value="formState?.name" type="text" readonly></FormKit>
        <FormKit
          name="displayName"
          label="显示名称"
          type="text"
          validation="required"
          :value="formState?.displayName"
        ></FormKit>
        <FormKit
          name="priority"
          label="权重"
          type="number"
          validation="required|number"
          :value="formState?.priority ?? 0"
          help="数字越大越靠前"
        ></FormKit>
        <FormKit
          name="defaultSort"
          label="默认排序"
          type="select"
          :options="defaultSortOptions"
          :value="formState?.defaultSort || 'time_desc'"
          help="相册页打开时使用的排序，可在前台随时切换"
        ></FormKit>
        <FormKit
          name="attachmentGroupName"
          label="绑定附件分组"
          type="select"
          :options="attachmentGroupOptions"
          :value="formState?.attachmentGroupName || ''"
          help="保存后导入该附件分组的图片，后续新增、修改和删除会同步；手动添加的图片不受影响"
        ></FormKit>
      </div>
    </div>
  </FormKit>
  <div class=":uno: py-5">
    <div class=":uno: border-t border-border"></div>
  </div>
  <div class=":uno: gap-4 grid md:gap-6 md:grid-cols-4">
    <div class=":uno: md:col-span-1">
      <div class=":uno: top-0 sticky">
        <span class=":uno: text-base text-foreground font-medium">元数据</span>
      </div>
    </div>
    <div class=":uno: md:col-span-3">
      <AnnotationsForm
        ref="annotationsForm"
        :value="formState?.annotations || {}"
        kind="PhotoGroup"
        group="core.halo.run"
      />
    </div>
  </div>
</template>
