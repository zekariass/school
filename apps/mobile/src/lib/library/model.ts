import type { LibraryCategory, LibraryResource } from './types';

/** The pure part of the library screens. Who may read what is the API's; nothing is filtered here. */

export interface SchoolChoice {
  id: string;
  name: string;
}

/** The schools worth asking: the caller's memberships and their children's schools, each once. */
export function librarySchools(
  memberships: readonly { schoolId: string; schoolName: string }[] | undefined,
  children: readonly { schools: readonly { schoolId: string; schoolName: string }[] }[] | undefined,
): SchoolChoice[] {
  const found = new Map<string, string>();
  for (const entry of [...(memberships ?? []), ...(children ?? []).flatMap((child) => child.schools)]) {
    if (!found.has(entry.schoolId)) found.set(entry.schoolId, entry.schoolName);
  }
  return [...found].map(([id, name]) => ({ id, name }));
}

/** A search is sent from two characters on (the API's rule); anything shorter is no search. */
export function searchTerm(text: string): string {
  const term = text.trim().slice(0, 100);
  return term.length >= 2 ? term : '';
}

/** A category's name in the reader's language, else whatever name it has. */
export function categoryName(category: Pick<LibraryCategory, 'name'>, locale: string): string {
  return category.name[locale] ?? Object.values(category.name)[0] ?? '';
}

/** A link is opened only when it is a plain http or https address without credentials; returns it with its host. */
export function safeLink(url: string | null | undefined): { href: string; host: string } | null {
  if (!url || /[\s\u0000-\u001f\u007f\\]/.test(url)) return null;
  const match = /^https?:\/\/([^/?#]+)/i.exec(url);
  const host = match?.[1];
  if (!host || host.includes('@')) return null;
  return { href: url, host };
}

export type ViewerKind = 'link' | 'image' | 'pdf' | 'audio' | 'file' | 'none';

export function viewerKind(resource: Pick<LibraryResource, 'media' | 'externalUrl'>): ViewerKind {
  const media = resource.media;
  if (!media) return resource.externalUrl ? 'link' : 'none';
  if (media.kind === 'IMAGE') return 'image';
  if (media.kind === 'AUDIO') return 'audio';
  return media.variants.includes('PDF_PREVIEW') ? 'pdf' : 'file';
}

/** The file itself: only where the API says this reader may download, and never for a picture (no original is signed). */
export function canOpenOriginal(resource: Pick<LibraryResource, 'media' | 'capabilities'>): boolean {
  return resource.capabilities.canDownload && !!resource.media && resource.media.kind !== 'IMAGE';
}
