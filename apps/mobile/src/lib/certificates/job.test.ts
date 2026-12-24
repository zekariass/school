import { describe, expect, it } from 'vitest';

import { BACKGROUND_ID, JPEG_BYTES, certificateFixture } from './fixtures';
import { buildPrintJob } from './job';
import type { ImageDeps } from './images';

const deps = (asked: string[]): ImageDeps => ({
  link: async (mediaId, variant) => {
    asked.push(`${mediaId}:${variant}`);
    return `https://files.test/${mediaId}`;
  },
  download: async () => JPEG_BYTES,
});

describe('buildPrintJob', () => {
  it('builds the document, the sheet size and the orientation of the first certificate', async () => {
    const asked: string[] = [];
    const view = certificateFixture({}, { backgroundMediaId: BACKGROUND_ID });
    const job = await buildPrintJob([view], deps(asked), { dataSaver: false });
    expect(job).not.toBeNull();
    expect(job!.html).toContain('data:image/jpeg;base64,');
    expect(job).toMatchObject({ width: 842, height: 595, landscape: true });
    expect(asked).toEqual([`${BACKGROUND_ID}:LARGE`]);
  });

  it('asks MEDIUM pictures with the data saver on', async () => {
    const asked: string[] = [];
    await buildPrintJob([certificateFixture({}, { backgroundMediaId: BACKGROUND_ID })], deps(asked), { dataSaver: true });
    expect(asked).toEqual([`${BACKGROUND_ID}:MEDIUM`]);
  });

  it('builds nothing for an empty selection', async () => {
    expect(await buildPrintJob([], deps([]), { dataSaver: false })).toBeNull();
  });
});
