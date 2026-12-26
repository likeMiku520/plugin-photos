import type { Photo } from "@/api/generated";
import {
  deriveExternalLinkName,
  invalidExternalLinkLines,
  parseExternalLinkInput,
  planExternalLinkSync,
} from "@/utils/externalLink";
import { describe, expect, it } from "vitest";

function photo(name: string, url: string): Photo {
  return {
    apiVersion: "core.halo.run/v1alpha1",
    kind: "Photo",
    metadata: { name },
    spec: { displayName: name, url },
  };
}

describe("external link helpers", () => {
  it("parses one link per line, trims blanks, skips comments and removes duplicates", () => {
    expect(
      parseExternalLinkInput("  https://a.example/1.jpg  \n\n# note\nhttps://a.example/1.jpg\nhttps://b.example/2.png"),
    ).toEqual(["https://a.example/1.jpg", "https://b.example/2.png"]);
  });

  it("only accepts http and https image links", () => {
    expect(invalidExternalLinkLines("https://a.example/1.jpg\nftp://a.example/2.jpg\nnot-a-link\n# ignored")).toEqual([
      2, 3,
    ]);
    expect(deriveExternalLinkName("https://a.example/path/%E5%9B%BE.jpg?width=400")).toBe("图.jpg");
  });

  it("plans removals, duplicate cleanup and additions without recreating kept links", () => {
    const existing = [
      photo("photo-1", "https://a.example/1.jpg"),
      photo("photo-2", "https://a.example/2.jpg"),
      photo("photo-3", "https://a.example/2.jpg"),
    ];
    expect(planExternalLinkSync(existing, ["https://a.example/1.jpg", "https://a.example/3.jpg"])).toEqual({
      removed: [existing[1], existing[2]],
      added: ["https://a.example/3.jpg"],
    });
  });
});
