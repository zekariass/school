import { describe, expect, it } from 'vitest';

import { BACKGROUND_ID, EMBLEM_ID, JPEG_BYTES, LOGO_ID } from './fixtures';
import { resolveImages, variantsFor, SHEET_LARGE_LIMIT, type ImageDeps, type PrintVariant } from './images';

function deps(options: { failLarge?: boolean; failIds?: string[]; notAnImage?: string[] } = {}) {
  const asked: [string, PrintVariant][] = [];
  const downloaded: string[] = [];
  const value: ImageDeps = {
    link: async (mediaId, variant) => {
      asked.push([mediaId, variant]);
      if (options.failIds?.includes(mediaId)) throw new Error('refused');
      if (options.failLarge && variant === 'LARGE') throw new Error('no such variant');
      return `https://files.test/${mediaId}/${variant}`;
    },
    download: async (url) => {
      downloaded.push(url);
      return options.notAnImage?.some((id) => url.includes(id)) ? new TextEncoder().encode('<html>denied</html>') : JPEG_BYTES;
    },
  };
  return { value, asked, downloaded };
}

describe('variantsFor', () => {
  it('asks the print rendition of the art, the medium one for the logo (it has no LARGE)', () => {
    expect(variantsFor('logo', { dataSaver: false, count: 1 })).toEqual(['MEDIUM']);
    for (const kind of ['background', 'emblem', 'signature'] as const) expect(variantsFor(kind, { dataSaver: false, count: 1 })).toEqual(['LARGE', 'MEDIUM']);
  });
  it('asks MEDIUM art with the data saver on and on a long sheet', () => {
    expect(variantsFor('background', { dataSaver: true, count: 1 })).toEqual(['MEDIUM']);
    expect(variantsFor('background', { dataSaver: false, count: SHEET_LARGE_LIMIT })).toEqual(['LARGE', 'MEDIUM']);
    expect(variantsFor('background', { dataSaver: false, count: SHEET_LARGE_LIMIT + 1 })).toEqual(['MEDIUM']);
  });
});

describe('resolveImages', () => {
  const requests = [
    { mediaId: LOGO_ID, kind: 'logo' as const },
    { mediaId: BACKGROUND_ID, kind: 'background' as const },
    { mediaId: EMBLEM_ID, kind: 'emblem' as const },
  ];

  it('turns every picture into an inline image, in memory', async () => {
    const { value, asked } = deps();
    const pictures = await resolveImages(requests, value, { dataSaver: false, count: 1 });
    expect(pictures.get(LOGO_ID)).toMatch(/^data:image\/jpeg;base64,/);
    expect(pictures.get(BACKGROUND_ID)).toMatch(/^data:image\/jpeg;base64,/);
    expect(asked.filter(([id]) => id === LOGO_ID)).toEqual([[LOGO_ID, 'MEDIUM']]);
    expect(asked.filter(([id]) => id === BACKGROUND_ID)).toEqual([[BACKGROUND_ID, 'LARGE']]);
  });

  it('fetches a picture once however many certificates use it', async () => {
    const { value, asked } = deps();
    await resolveImages([...requests, ...requests, ...requests], value, { dataSaver: false, count: 3 });
    expect(asked).toHaveLength(3);
  });

  it('falls back to MEDIUM when the API has no LARGE, then drops what cannot be fetched', async () => {
    const fallback = deps({ failLarge: true });
    const pictures = await resolveImages(requests, fallback.value, { dataSaver: false, count: 1 });
    expect(pictures.get(BACKGROUND_ID)).toMatch(/^data:image\/jpeg/);
    expect(fallback.asked.filter(([id]) => id === BACKGROUND_ID).map(([, variant]) => variant)).toEqual(['LARGE', 'MEDIUM']);

    const broken = deps({ failIds: [EMBLEM_ID], notAnImage: [BACKGROUND_ID] });
    const partial = await resolveImages(requests, broken.value, { dataSaver: false, count: 1 });
    expect(partial.get(EMBLEM_ID)).toBeNull();
    expect(partial.get(BACKGROUND_ID)).toBeNull();
    expect(partial.get(LOGO_ID)).toMatch(/^data:image\/jpeg/);
  });
});
