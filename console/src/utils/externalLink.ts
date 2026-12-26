import type { Photo } from "@/api/generated";

export const EXTERNAL_LINK_LABEL = "photos.halo.run/external-link";
export const EXTERNAL_LINK_SELECTOR = `${EXTERNAL_LINK_LABEL}=true`;

export function parseExternalLinkInput(text: string): string[] {
  const seen = new Set<string>();
  const urls: string[] = [];
  for (const line of text.split(/\r?\n/)) {
    const url = line.trim();
    if (!url || url.startsWith("#") || seen.has(url)) continue;
    seen.add(url);
    urls.push(url);
  }
  return urls;
}

export function isValidExternalLink(url: string): boolean {
  try {
    const protocol = new URL(url).protocol;
    return protocol === "http:" || protocol === "https:";
  } catch {
    return false;
  }
}

export function invalidExternalLinkLines(text: string): number[] {
  const lines = text.split(/\r?\n/);
  const result: number[] = [];
  lines.forEach((line, index) => {
    const url = line.trim();
    if (url && !url.startsWith("#") && !isValidExternalLink(url)) {
      result.push(index + 1);
    }
  });
  return result;
}

export function deriveExternalLinkName(url: string): string {
  try {
    const filename = new URL(url).pathname.split("/").pop();
    return filename ? decodeURIComponent(filename) : "未命名";
  } catch {
    return "未命名";
  }
}

export function planExternalLinkSync(existing: Photo[], desiredUrls: string[]) {
  const desired = new Set(desiredUrls);
  const kept = new Set<string>();
  const removed: Photo[] = [];
  for (const photo of existing) {
    const url = photo.spec?.url || "";
    if (!desired.has(url) || kept.has(url)) {
      removed.push(photo);
    } else {
      kept.add(url);
    }
  }
  return {
    removed,
    added: desiredUrls.filter((url) => !kept.has(url)),
  };
}
