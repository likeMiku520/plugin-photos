import { attachmentDisplayName, findAttachmentNameConflicts } from "@/utils/attachmentImport";
import { describe, expect, it } from "vitest";
import { photos } from "./fixtures";

describe("attachmentImport", () => {
  it("uses alt text and falls back to the decoded URL filename", () => {
    expect(attachmentDisplayName({ url: "/upload/a.jpg", alt: "  山间日出  " })).toBe("山间日出");
    expect(attachmentDisplayName({ url: "/upload/%E6%B5%B7%E8%BE%B9.webp", alt: "" }))
      .toBe("海边.webp");
  });

  it("finds existing photos with the same destination display name", () => {
    const conflicts = findAttachmentNameConflicts(
      [
        { url: "/upload/sunrise.jpg", alt: "山间日出" },
        { url: "/upload/new.jpg", alt: "新照片" },
      ],
      photos,
    );

    expect(conflicts).toHaveLength(1);
    expect(conflicts[0]?.name).toBe("山间日出");
    expect(conflicts[0]?.photos.map((photo) => photo.metadata.name)).toEqual(["photo-1"]);
  });
});
