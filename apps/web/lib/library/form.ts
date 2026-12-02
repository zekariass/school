import { safeExternalHref, LINK_ONLY_TYPES } from "./view";
import type { LibraryCapabilities, LibraryResource, ResourceCreate, ResourceUpdate } from "./types";

export const MAX_TITLE = 200;
export const MAX_DESCRIPTION = 4000;
export const MAX_SHORT = 200;
export const MAX_LICENSE_DETAILS = 1000;
export const MAX_URL = 2048;
export const MAX_ISBN = 20;
export const MAX_REASON = 500;

/** The uploaded file of the form (ids only: the uploader already holds the READY media). */
export interface FormFile {
  mediaId: string;
  kind: string;
  mimeType: string;
}

export interface ResourceFormState {
  title: string;
  description: string;
  resourceType: string;
  /** A file or a link; a type that is only ever a link (VIDEO, LINK) forces "link". */
  contentMode: "file" | "link";
  media: FormFile | null;
  externalUrl: string;
  licenseType: string;
  licenseDetails: string;
  /** The rights attestation: the author may share this work (spec section 35). Stored by the API with who and when. */
  rightsConfirmed: boolean;
  downloadable: boolean;
  gradeLevelId: string;
  subjectId: string;
  categoryId: string;
  languageCode: string;
  authorName: string;
  publisher: string;
  isbn: string;
  ownerType: "TEACHER" | "SCHOOL";
}

/** A new, empty form. The type starts at the first the school offers (NOTES when it is offered). */
export function initialForm(capabilities?: Pick<LibraryCapabilities, "resourceTypes">): ResourceFormState {
  const types = capabilities?.resourceTypes ?? [];
  const resourceType = types.includes("NOTES") ? "NOTES" : (types[0] ?? "NOTES");
  return {
    title: "",
    description: "",
    resourceType,
    contentMode: LINK_ONLY_TYPES.includes(resourceType) ? "link" : "file",
    media: null,
    externalUrl: "",
    licenseType: "UNKNOWN",
    licenseDetails: "",
    rightsConfirmed: false,
    downloadable: false,
    gradeLevelId: "",
    subjectId: "",
    categoryId: "",
    languageCode: "",
    authorName: "",
    publisher: "",
    isbn: "",
    ownerType: "TEACHER",
  };
}

/** The form of an existing resource. The attestation starts unticked: a change of file, link or licence asks for it again. */
export function formFromResource(resource: LibraryResource): ResourceFormState {
  return {
    title: resource.title,
    description: resource.description ?? "",
    resourceType: resource.resourceType,
    contentMode: resource.media ? "file" : resource.externalUrl ? "link" : LINK_ONLY_TYPES.includes(resource.resourceType) ? "link" : "file",
    media: resource.media ? { mediaId: resource.media.id, kind: resource.media.kind, mimeType: resource.media.mimeType } : null,
    externalUrl: resource.externalUrl ?? "",
    licenseType: resource.licenseType,
    licenseDetails: resource.licenseDetails ?? "",
    rightsConfirmed: false,
    downloadable: resource.downloadable,
    gradeLevelId: resource.gradeLevelId ?? "",
    subjectId: resource.subjectId ?? "",
    categoryId: resource.categoryId ?? "",
    languageCode: resource.languageCode ?? "",
    authorName: resource.authorName ?? "",
    publisher: resource.publisher ?? "",
    isbn: resource.isbn ?? "",
    ownerType: resource.ownerType === "SCHOOL" ? "SCHOOL" : "TEACHER",
  };
}

/** What the person asked to store as the content: the file or the link, never both. */
function content(state: ResourceFormState): { mediaId?: string; externalUrl?: string } {
  if (state.contentMode === "link" || LINK_ONLY_TYPES.includes(state.resourceType)) {
    const url = state.externalUrl.trim();
    return url ? { externalUrl: url } : {};
  }
  return state.media ? { mediaId: state.media.mediaId } : {};
}

/** Changing the type moves a file to a link and back as the type needs. */
export function withType(state: ResourceFormState, resourceType: string): ResourceFormState {
  if (LINK_ONLY_TYPES.includes(resourceType)) return { ...state, resourceType, contentMode: "link", media: null, downloadable: false };
  return { ...state, resourceType };
}

export type FormProblem =
  | "titleRequired"
  | "titleTooLong"
  | "typeRequired"
  | "descriptionTooLong"
  | "urlInvalid"
  | "urlTooLong"
  | "textTooLong"
  | "downloadNeedsOpenLicense"
  | "downloadNeedsFile"
  | "rightsRequired";

const len = (text: string) => [...text.trim()].length;

/** What is wrong with the form before it is sent (the API checks again and its words are shown when it refuses). */
export function formProblems(state: ResourceFormState, capabilities: Pick<LibraryCapabilities, "openLicenseTypes"> | undefined, resource?: LibraryResource): FormProblem[] {
  const problems: FormProblem[] = [];
  if (len(state.title) === 0) problems.push("titleRequired");
  else if (len(state.title) > MAX_TITLE) problems.push("titleTooLong");
  if (!state.resourceType) problems.push("typeRequired");
  if (len(state.description) > MAX_DESCRIPTION) problems.push("descriptionTooLong");
  const url = state.externalUrl.trim();
  if (state.contentMode === "link" && url) {
    if (url.length > MAX_URL) problems.push("urlTooLong");
    else if (!safeExternalHref(url) || /\s/.test(url)) problems.push("urlInvalid");
  }
  if ([state.authorName, state.publisher].some((v) => len(v) > MAX_SHORT) || len(state.licenseDetails) > MAX_LICENSE_DETAILS || len(state.isbn) > MAX_ISBN) {
    problems.push("textTooLong");
  }
  if (state.downloadable) {
    const open = capabilities?.openLicenseTypes ?? [];
    if (!open.includes(state.licenseType)) problems.push("downloadNeedsOpenLicense");
    if (!content(state).mediaId) problems.push("downloadNeedsFile");
  }
  if (resource && needsRightsAgain(state, resource) && !state.rightsConfirmed) problems.push("rightsRequired");
  return problems;
}

/** A new file, link or licence of a published resource needs the attestation again (422 `library.rights_required` otherwise). */
export function needsRightsAgain(state: ResourceFormState, resource: LibraryResource): boolean {
  if (resource.status !== "PUBLISHED") return false;
  const c = content(state);
  const fileChanged = c.mediaId !== undefined && c.mediaId !== resource.media?.id;
  const linkChanged = c.externalUrl !== undefined && c.externalUrl !== (resource.externalUrl ?? "");
  return fileChanged || linkChanged || state.licenseType !== resource.licenseType;
}

const text = (value: string): string | undefined => {
  const trimmed = value.trim();
  return trimmed ? trimmed : undefined;
};

/** The body of a new resource: only what was filled in. It is saved as a draft; publishing is its own step. */
export function buildCreateBody(state: ResourceFormState, canChooseOwner: boolean): ResourceCreate {
  const body: ResourceCreate = {
    title: state.title.trim(),
    resourceType: state.resourceType,
    licenseType: state.licenseType,
    ...content(state),
  };
  const optional: [keyof ResourceCreate, string | undefined][] = [
    ["description", text(state.description)],
    ["gradeLevelId", text(state.gradeLevelId)],
    ["subjectId", text(state.subjectId)],
    ["categoryId", text(state.categoryId)],
    ["languageCode", text(state.languageCode)],
    ["authorName", text(state.authorName)],
    ["publisher", text(state.publisher)],
    ["isbn", text(state.isbn)],
    ["licenseDetails", text(state.licenseDetails)],
  ];
  for (const [key, value] of optional) if (value !== undefined) (body as Record<string, unknown>)[key] = value;
  if (state.downloadable) body.downloadable = true;
  if (state.rightsConfirmed) body.rightsConfirmed = true;
  if (canChooseOwner && state.ownerType === "SCHOOL") body.ownerType = "SCHOOL";
  return body;
}

const CLEARABLE = ["gradeLevelId", "subjectId", "categoryId", "languageCode", "description", "authorName", "publisher", "isbn", "licenseDetails"] as const;

/**
 * The body of an edit: only what changed. A field that was emptied is named in `clear` (only some can be cleared); the file or
 * link replaces the old one; the version the person saw travels as `expectedVersion`. The attestation is sent when it is ticked.
 */
export function buildUpdateBody(state: ResourceFormState, resource: LibraryResource): ResourceUpdate {
  const before = formFromResource(resource);
  const body: ResourceUpdate = {};
  const clear: string[] = [];
  const target = body as Record<string, unknown>;
  for (const key of CLEARABLE) {
    const now = state[key].trim();
    if (now === before[key].trim()) continue;
    if (now === "") clear.push(key);
    else target[key] = now;
  }
  if (clear.length > 0) body.clear = clear;
  if (state.title.trim() !== before.title.trim()) body.title = state.title.trim();
  if (state.resourceType !== before.resourceType) body.resourceType = state.resourceType;
  if (state.licenseType !== before.licenseType) body.licenseType = state.licenseType;
  if (state.downloadable !== before.downloadable) body.downloadable = state.downloadable;
  const c = content(state);
  if (c.mediaId !== undefined && c.mediaId !== resource.media?.id) body.mediaId = c.mediaId;
  if (c.externalUrl !== undefined && c.externalUrl !== (resource.externalUrl ?? "")) body.externalUrl = c.externalUrl;
  if (state.rightsConfirmed) body.rightsConfirmed = true;
  if (Object.keys(body).length > 0) body.expectedVersion = resource.version;
  return body;
}

/** True when the update says anything beyond the version. */
export function hasChanges(body: ResourceUpdate): boolean {
  return Object.keys(body).some((key) => key !== "expectedVersion");
}

const AUDIO_TYPES = ["audio/mpeg", "audio/ogg", "audio/wav"] as const;
const IMAGE_AND_PDF = ["image/jpeg", "image/png", "image/webp", "application/pdf"] as const;

/**
 * The file types the picker offers for a resource type (the purpose LIBRARY takes images, PDFs and audio; the API checks
 * again): an audio resource takes audio, a PDF takes a PDF, any other document type a PDF or a picture.
 */
export function allowedMimeTypesFor(resourceType: string): readonly string[] {
  if (resourceType === "AUDIO") return AUDIO_TYPES;
  if (resourceType === "PDF") return ["application/pdf"];
  return IMAGE_AND_PDF;
}

/** The same body gets the same `Idempotency-Key` while a create is retried; a changed form gets a new one. */
export function submissionFingerprint(body: ResourceCreate): string {
  return JSON.stringify(body, Object.keys(body).sort());
}
