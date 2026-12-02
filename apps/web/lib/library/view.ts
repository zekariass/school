import { ApiRequestError } from "@/lib/api-error";
import type { LibraryCapabilities, LibraryCategory, LibraryCollection, LibraryResource, LibraryStatus } from "./types";

/** Resource types that are only ever a link: the library hosts no video (D33). The API decides again. */
export const LINK_ONLY_TYPES: readonly string[] = ["VIDEO", "LINK"];

/** The vocabularies the catalog has labels for. Anything else the API may add later shows as its code. */
export const KNOWN_TYPES = ["BOOK", "NOTES", "PDF", "DOCUMENT", "PRESENTATION", "AUDIO", "VIDEO", "REVISION", "EXAM_PAPER", "LINK"] as const;
export const KNOWN_LICENSES = ["OWNED", "CC_BY", "CC_BY_SA", "CC_BY_NC", "PUBLIC_DOMAIN", "LICENSED", "UNKNOWN"] as const;
export const KNOWN_STATUSES = ["DRAFT", "PENDING_REVIEW", "PUBLISHED", "TAKEN_DOWN", "ARCHIVED"] as const;

/** The value if it is one of `known`, else `fallback` (so a label key always exists). */
export function knownOr<T extends string>(value: string | null | undefined, known: readonly T[], fallback: T): T {
  return (known as readonly string[]).includes(value ?? "") ? (value as T) : fallback;
}

/** How a resource is opened. */
export type FileKind = "IMAGE" | "PDF" | "AUDIO" | "LINK" | "FILE";

export function fileKind(resource: Pick<LibraryResource, "media" | "externalUrl">): FileKind {
  const media = resource.media;
  if (media) {
    if (media.kind === "IMAGE") return "IMAGE";
    if (media.kind === "AUDIO") return "AUDIO";
    if (media.mimeType === "application/pdf") return "PDF";
    return "FILE";
  }
  return resource.externalUrl ? "LINK" : "FILE";
}

/**
 * The address of a link resource when it is a plain http or https address without a user name or password, else null.
 * The API refuses anything else, so this only protects the page from an answer it should never get (`javascript:`, `data:`).
 */
export function safeExternalHref(raw: string | null | undefined): string | null {
  if (!raw) return null;
  try {
    const url = new URL(raw);
    if ((url.protocol !== "http:" && url.protocol !== "https:") || url.username || url.password || !url.hostname) return null;
    return url.href;
  } catch {
    return null;
  }
}

/** Only the host of a link ("example.org"), for a card: never the whole address and never anything that was typed after it. */
export function hostOf(raw: string | null | undefined): string | null {
  const href = safeExternalHref(raw);
  return href ? new URL(href).hostname : null;
}

export interface ResourceActions {
  edit: boolean;
  publish: boolean;
  unpublish: boolean;
  archive: boolean;
  delete: boolean;
  takeDown: boolean;
  reinstate: boolean;
  /** Download the original (a document or audio file; never an image, which is only served as variants). */
  download: boolean;
  report: boolean;
  /** Who may read and change the access rules and the curriculum tags: the people who may edit. */
  access: boolean;
  objectives: boolean;
}

/**
 * Which buttons the resource page shows. They follow the resource's own `capabilities`; the status only decides which of the
 * moves from a published or taken-down resource is meaningful (the API sends no capability for those, and still answers 409 for
 * a move it does not allow). Nothing here looks at who the viewer is.
 */
export function resourceActions(resource: LibraryResource, library: Pick<LibraryCapabilities, "canManage"> | undefined): ResourceActions {
  const c = resource.capabilities;
  const status = resource.status;
  return {
    edit: !!c.canEdit,
    publish: !!c.canPublish,
    unpublish: !!c.canEdit && status === "PUBLISHED",
    archive: !!c.canEdit && (status === "PUBLISHED" || status === "DRAFT"),
    delete: !!c.canDelete,
    takeDown: !!c.canTakeDown,
    reinstate: !!library?.canManage && status === "TAKEN_DOWN",
    download: !!c.canDownload && !!resource.media && resource.media.kind !== "IMAGE",
    report: !!c.canReport,
    access: !!c.canEdit,
    objectives: !!c.canEdit,
  };
}

/** True when the card should draw attention: not the normal published state. */
export function isOutOfCirculation(status: LibraryStatus): boolean {
  return status !== "PUBLISHED";
}

/** A text kept per language: the viewer's language, else English, else the first the API sent. */
export function localizedName(map: Readonly<Record<string, string>> | undefined, locale: string): string {
  if (!map) return "";
  return map[locale] ?? map.en ?? Object.values(map)[0] ?? "";
}

export interface CategoryOption {
  id: string;
  label: string;
  depth: number;
  parentId?: string;
}

/** The categories as one flat list in tree order (a parent, then its children), each with its name in the viewer's language. */
export function categoryOptions(categories: readonly LibraryCategory[] | undefined, locale: string): CategoryOption[] {
  const all = [...(categories ?? [])].sort((a, b) => a.sortOrder - b.sortOrder);
  const ids = new Set(all.map((c) => c.id));
  const children = new Map<string, LibraryCategory[]>();
  const roots: LibraryCategory[] = [];
  for (const category of all) {
    if (category.parentId && ids.has(category.parentId)) {
      const list = children.get(category.parentId) ?? [];
      list.push(category);
      children.set(category.parentId, list);
    } else roots.push(category);
  }
  const out: CategoryOption[] = [];
  const seen = new Set<string>();
  const walk = (category: LibraryCategory, depth: number) => {
    if (seen.has(category.id)) return;
    seen.add(category.id);
    out.push({ id: category.id, label: localizedName(category.name, locale), depth, parentId: category.parentId });
    for (const child of children.get(category.id) ?? []) walk(child, depth + 1);
  };
  for (const root of roots) walk(root, 0);
  return out;
}

/** The label of one category, or empty when it is unknown. */
export function categoryLabel(categories: readonly LibraryCategory[] | undefined, id: string | undefined, locale: string): string {
  const found = (categories ?? []).find((c) => c.id === id);
  return found ? localizedName(found.name, locale) : "";
}

/** The controls of a collection: its owner edits and deletes it; a library manager may also delete a school-visible one. */
export function collectionActions(collection: LibraryCollection, library: Pick<LibraryCapabilities, "canManage" | "canContribute"> | undefined) {
  return {
    edit: collection.mine,
    delete: collection.mine || (!!library?.canManage && collection.visibility === "SCHOOL"),
  };
}

/** Moves the item at `index` by `delta` places (up is -1); the same list when it cannot move. */
export function moveItem<T>(list: readonly T[], index: number, delta: -1 | 1): T[] {
  const to = index + delta;
  if (index < 0 || index >= list.length || to < 0 || to >= list.length) return [...list];
  const next = [...list];
  const [item] = next.splice(index, 1);
  next.splice(to, 0, item!);
  return next;
}

/** The most resources a collection holds (the API refuses more with 422 `library.too_many_items`). */
export const COLLECTION_MAX = 200;

/** True when the API answered that the school has not turned the library on (403 `library.feature_disabled`). */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === "library.feature_disabled";
}

/** True for a 404 (the page says "nothing here" without saying why). */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 404;
}
