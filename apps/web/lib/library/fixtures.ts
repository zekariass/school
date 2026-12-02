import type { LibraryCapabilities, LibraryCategory, LibraryCollection, LibraryResource } from "./types";

/** Test data shaped like the API's answers (the generated types keep it honest). */
export function resource(over: Omit<Partial<LibraryResource>, "capabilities"> & { capabilities?: Partial<LibraryResource["capabilities"]> } = {}): LibraryResource {
  const { capabilities, ...rest } = over;
  return {
    id: "r1",
    schoolId: "sch-1",
    title: "Fractions revision",
    description: "Practice sheets.\nWith answers.",
    resourceType: "NOTES",
    ownerType: "TEACHER",
    status: "PUBLISHED",
    licenseType: "OWNED",
    downloadable: false,
    rightsConfirmed: true,
    heldByModeration: false,
    mine: false,
    objectives: [],
    createdAt: "2026-12-01T08:00:00Z",
    updatedAt: "2026-12-01T08:00:00Z",
    version: 3,
    capabilities: { canEdit: false, canPublish: false, canDelete: false, canTakeDown: false, canDownload: false, canReport: false, ...capabilities },
    ...rest,
  };
}

export const PDF_MEDIA = { id: "m-pdf", kind: "DOCUMENT", mimeType: "application/pdf", variants: ["PDF_PREVIEW"] } as const;
export const IMAGE_MEDIA = { id: "m-img", kind: "IMAGE", mimeType: "image/jpeg", variants: ["THUMB", "SMALL", "MEDIUM"], width: 800, height: 600 } as const;
export const AUDIO_MEDIA = { id: "m-audio", kind: "AUDIO", mimeType: "audio/mpeg", variants: [] } as const;

export function capabilities(over: Partial<LibraryCapabilities> = {}): LibraryCapabilities {
  return {
    canContribute: true,
    canManage: false,
    canSharePublicly: false,
    licenseTypes: ["OWNED", "CC_BY", "CC_BY_SA", "CC_BY_NC", "PUBLIC_DOMAIN", "LICENSED", "UNKNOWN"],
    openLicenseTypes: ["OWNED", "CC_BY", "CC_BY_SA", "CC_BY_NC", "PUBLIC_DOMAIN"],
    resourceTypes: ["BOOK", "NOTES", "PDF", "DOCUMENT", "PRESENTATION", "AUDIO", "VIDEO", "REVISION", "EXAM_PAPER", "LINK"],
    ...over,
  };
}

export function collection(over: Partial<LibraryCollection> = {}): LibraryCollection {
  return {
    id: "c1",
    title: "Term 1 maths",
    description: "Everything for term one.",
    mine: true,
    resourceCount: 2,
    visibility: "PRIVATE",
    version: 1,
    createdAt: "2026-12-01T08:00:00Z",
    updatedAt: "2026-12-01T08:00:00Z",
    ...over,
  };
}

export function category(id: string, name: string, over: Partial<LibraryCategory> = {}): LibraryCategory {
  return { id, name: { en: name }, sortOrder: 0, ...over };
}
