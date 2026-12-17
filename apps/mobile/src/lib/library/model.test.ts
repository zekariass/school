import { describe, expect, it } from 'vitest';

import { canOpenOriginal, categoryName, librarySchools, safeLink, searchTerm, viewerKind } from './model';
import type { LibraryResource } from './types';

const media = (kind: string, variants: string[] = []) => ({ id: 'm', kind, mimeType: 'x/y', variants }) as unknown as NonNullable<LibraryResource['media']>;
const capabilities = (canDownload: boolean) => ({ canDownload }) as LibraryResource['capabilities'];

describe('the library model', () => {
  it('opens only plain http and https links', () => {
    expect(safeLink('https://example.org/a?b=1')).toEqual({ href: 'https://example.org/a?b=1', host: 'example.org' });
    for (const bad of ['javascript:alert(1)', 'https://user@example.org', 'ftp://example.org', 'https://exa mple.org', '', undefined]) expect(safeLink(bad)).toBeNull();
  });
  it('chooses the viewer from what the API sent', () => {
    expect(viewerKind({ media: media('DOCUMENT', ['PDF_PREVIEW']) })).toBe('pdf');
    expect(viewerKind({ media: media('AUDIO') })).toBe('audio');
    expect(viewerKind({ externalUrl: 'https://example.org' })).toBe('link');
    expect(viewerKind({})).toBe('none');
  });
  it('offers the original only with the capability and never for a picture', () => {
    expect(canOpenOriginal({ media: media('DOCUMENT'), capabilities: capabilities(true) })).toBe(true);
    expect(canOpenOriginal({ media: media('DOCUMENT'), capabilities: capabilities(false) })).toBe(false);
    expect(canOpenOriginal({ media: media('IMAGE'), capabilities: capabilities(true) })).toBe(false);
  });
  it('searches from two characters, names categories and lists each school once', () => {
    expect(searchTerm(' a ')).toBe('');
    expect(searchTerm(' ab ')).toBe('ab');
    expect(categoryName({ name: { xx: 'Only' } }, 'en')).toBe('Only');
    expect(librarySchools([{ schoolId: 's', schoolName: 'S' }], [{ schools: [{ schoolId: 's', schoolName: 'S' }] }])).toEqual([{ id: 's', name: 'S' }]);
  });
});
