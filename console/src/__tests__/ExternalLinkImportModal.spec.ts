import { photosConsoleApiClient, photosCoreApiClient } from "@/api";
import type { Photo, PhotoList } from "@/api/generated";
import ExternalLinkImportModal from "@/components/ExternalLinkImportModal.vue";
import { EXTERNAL_LINK_LABEL } from "@/utils/externalLink";
import { Toast } from "@halo-dev/components";
import { flushPromises, mount } from "@vue/test-utils";
import type { AxiosResponse } from "axios";
import { AxiosHeaders } from "axios";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { formKit, vueQuery } from "./fixtures";

const listPhotos = vi.mocked(photosConsoleApiClient.photo.listPhotos);
const createPhoto = vi.mocked(photosCoreApiClient.photo.createPhoto);
const deletePhoto = vi.mocked(photosConsoleApiClient.photo.deletePhoto);

function response<T>(data: T): AxiosResponse<T> {
  return { data, status: 200, statusText: "OK", headers: {}, config: { headers: new AxiosHeaders() } };
}

function photoList(items: Photo[]): PhotoList {
  return {
    items,
    page: 1,
    size: 240,
    total: items.length,
    totalPages: items.length ? 1 : 0,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
  };
}

function externalPhoto(name: string, url: string, groupName = "group-a"): Photo {
  return {
    apiVersion: "core.halo.run/v1alpha1",
    kind: "Photo",
    metadata: { name, labels: { [EXTERNAL_LINK_LABEL]: "true" } },
    spec: { displayName: name, url, groupName },
  };
}

function mountModal(defaultGroup = "group-a") {
  return mount(ExternalLinkImportModal, {
    props: { defaultGroup },
    global: { plugins: [vueQuery(), formKit] },
  });
}

beforeEach(() => {
  listPhotos.mockResolvedValue(response(photoList([])));
  createPhoto.mockResolvedValue(response(externalPhoto("photo-new", "https://images.example.com/new.jpg")));
  deletePhoto.mockResolvedValue(response(externalPhoto("photo-old", "https://images.example.com/old.jpg")));
});

describe("ExternalLinkImportModal", () => {
  it("loads the current group's saved external links into the textarea", async () => {
    const existing = [
      externalPhoto("photo-old-1", "https://images.example.com/old-1.jpg"),
      externalPhoto("photo-old-2", "https://images.example.com/old-2.jpg"),
    ];
    listPhotos.mockResolvedValue(response(photoList(existing)));
    const wrapper = mountModal();

    await vi.waitFor(() => {
      expect(wrapper.get("textarea").element).toHaveProperty("value", existing.map((p) => p.spec.url).join("\n"));
    });
    expect(listPhotos).toHaveBeenCalledWith(
      expect.objectContaining({
        page: 1,
        size: 240,
        group: "group-a",
        labelSelector: [`${EXTERNAL_LINK_LABEL}=true`],
      }),
    );
    expect(wrapper.text()).toContain("当前分组已有 2 条外链");
  });

  it("adds new links and removes rows deleted from the textarea", async () => {
    const existing = [
      externalPhoto("photo-old-1", "https://images.example.com/old-1.jpg"),
      externalPhoto("photo-old-2", "https://images.example.com/old-2.jpg"),
    ];
    listPhotos.mockResolvedValue(response(photoList(existing)));
    const wrapper = mountModal();
    await vi.waitFor(() => expect(wrapper.find("textarea").exists()).toBe(true));
    await vi.waitFor(() =>
      expect(wrapper.get("textarea").element).toHaveProperty("value", expect.stringContaining("old-1")),
    );

    const edited = "https://images.example.com/old-1.jpg\nhttps://images.example.com/new.jpg";
    await wrapper.get("textarea").setValue(edited);
    await vi.waitFor(() => expect((wrapper.vm as unknown as { urlText: string }).urlText).toBe(edited));
    const save = wrapper.findAll("button").find((button) => button.text() === "保存");
    await save?.trigger("click");

    await vi.waitFor(() => expect(deletePhoto).toHaveBeenCalledTimes(1));
    expect(deletePhoto).toHaveBeenCalledWith({ name: "photo-old-2", withAttachment: false });
    expect(createPhoto).toHaveBeenCalledTimes(1);
    expect(createPhoto.mock.calls[0]?.[0]?.photo).toMatchObject({
      metadata: {
        generateName: "photo-",
        labels: { [EXTERNAL_LINK_LABEL]: "true" },
      },
      spec: {
        url: "https://images.example.com/new.jpg",
        displayName: "new.jpg",
        groupName: "group-a",
        priority: 0,
      },
    });
    await vi.waitFor(() => expect(Toast.success).toHaveBeenCalledWith("外链已保存：新增 1 条，移除 1 条"));
    await vi.waitFor(() => expect(wrapper.emitted("close")).toBeTruthy());
  });

  it("allows clearing the list to remove every external link in the group", async () => {
    listPhotos.mockResolvedValue(
      response(photoList([externalPhoto("photo-old-1", "https://images.example.com/old-1.jpg")])),
    );
    const wrapper = mountModal();
    await vi.waitFor(() =>
      expect(wrapper.get("textarea").element).toHaveProperty("value", "https://images.example.com/old-1.jpg"),
    );

    await wrapper.get("textarea").setValue("");
    await vi.waitFor(() => expect((wrapper.vm as unknown as { urlText: string }).urlText).toBe(""));
    await wrapper
      .findAll("button")
      .find((button) => button.text() === "保存")
      ?.trigger("click");

    await vi.waitFor(() => expect(deletePhoto).toHaveBeenCalledTimes(1));
    expect(deletePhoto).toHaveBeenCalledWith({ name: "photo-old-1", withAttachment: false });
    expect(createPhoto).not.toHaveBeenCalled();
    await vi.waitFor(() => expect(Toast.success).toHaveBeenCalledWith("外链已保存：新增 0 条，移除 1 条"));
  });

  it("rejects non-http links before changing the gallery", async () => {
    const wrapper = mountModal();
    await flushPromises();
    await wrapper.get("textarea").setValue("not-a-url\nhttps://images.example.com/ok.jpg");
    await vi.waitFor(() =>
      expect((wrapper.vm as unknown as { urlText: string }).urlText).toBe(
        "not-a-url\nhttps://images.example.com/ok.jpg",
      ),
    );
    await wrapper
      .findAll("button")
      .find((button) => button.text() === "保存")
      ?.trigger("click");

    await vi.waitFor(() => expect(wrapper.text()).toContain("第 1 行不是有效的 http(s) 图片链接"));
    expect(createPhoto).not.toHaveBeenCalled();
    expect(deletePhoto).not.toHaveBeenCalled();
    expect(Toast.warning).toHaveBeenCalledWith("请先修正无效的图片链接");
  });
});
