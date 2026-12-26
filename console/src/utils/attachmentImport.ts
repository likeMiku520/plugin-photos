import type { Photo } from "@/api/generated";

export interface AttachmentImportItem {
  url: string;
  alt?: string;
}

export interface AttachmentNameConflict<T extends AttachmentImportItem> {
  item: T;
  name: string;
  photos: Photo[];
}

export function attachmentDisplayName(item: AttachmentImportItem): string {
  const alt = item.alt?.trim();
  if (alt) {
    return alt;
  }
  try {
    const path = new URL(item.url, "http://localhost").pathname;
    return decodeURIComponent(path.slice(path.lastIndexOf("/") + 1));
  } catch {
    return "";
  }
}

export function findAttachmentNameConflicts<T extends AttachmentImportItem>(
  items: T[],
  existingPhotos: Photo[],
): AttachmentNameConflict<T>[] {
  const photosByName = new Map<string, Photo[]>();
  for (const photo of existingPhotos) {
    const name = photo.spec?.displayName?.trim();
    if (!name) {
      continue;
    }
    const matches = photosByName.get(name) || [];
    matches.push(photo);
    photosByName.set(name, matches);
  }
  const conflicts: AttachmentNameConflict<T>[] = [];
  for (const item of items) {
    const name = attachmentDisplayName(item);
    const photos = name ? photosByName.get(name) : undefined;
    if (photos?.length) {
      conflicts.push({ item, name, photos });
    }
  }
  return conflicts;
}
