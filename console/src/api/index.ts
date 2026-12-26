import { axiosInstance, GroupV1alpha1Api } from "@halo-dev/api-client";
import {
  ConsoleApiPhotoHaloRunV1alpha1PhotoApi,
  ConsoleApiPhotoHaloRunV1alpha1PhotoGroupApi,
  PhotoGroupV1alpha1Api,
  PhotoV1alpha1Api,
} from "./generated";

const photosCoreApiClient = {
  photo: new PhotoV1alpha1Api(undefined, "", axiosInstance),
  group: new PhotoGroupV1alpha1Api(undefined, "", axiosInstance),
};

const photosConsoleApiClient = {
  photo: new ConsoleApiPhotoHaloRunV1alpha1PhotoApi(undefined, "", axiosInstance),
  group: new ConsoleApiPhotoHaloRunV1alpha1PhotoGroupApi(undefined, "", axiosInstance),
};

const attachmentGroupApi = new GroupV1alpha1Api(undefined, "", axiosInstance);

async function syncPhotoGroupAttachments(name: string): Promise<number> {
  const { data } = await axiosInstance.post<{ synced: number }>(
    `/apis/console.api.photo.halo.run/v1alpha1/photogroups/${encodeURIComponent(name)}/sync-attachments`,
  );
  return data.synced;
}

export { attachmentGroupApi, photosConsoleApiClient, photosCoreApiClient, syncPhotoGroupAttachments };
