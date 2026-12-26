import type { PhotoExif, PhotoGroupSpec } from "@/api/generated";

export type PhotoGroupSpecWithSettings = PhotoGroupSpec & {
  defaultSort?: string;
  attachmentGroupName?: string;
};

export interface PhotoGroupFormState {
  name?: string;
  displayName: string;
  priority: number;
  defaultSort?: string;
  attachmentGroupName?: string;
  annotations?: Record<string, unknown>;
}

export interface PhotoFormState {
  url: string;
  displayName: string;
  groupName?: string;
  description?: string;
  tags?: string[];
  annotations?: Record<string, unknown>;
  exif?: PhotoExif;
}
