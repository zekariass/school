import { describe, expect, it, vi } from 'vitest';

import { pdfFileName, sharePdf, type ShareDeps } from './share';

function deps(overrides: Partial<ShareDeps> = {}): ShareDeps & { calls: string[] } {
  const calls: string[] = [];
  const base: ShareDeps = {
    available: async () => {
      calls.push('available');
      return true;
    },
    fetchLink: async (mediaId) => {
      calls.push(`link:${mediaId}`);
      return 'https://files.example/signed';
    },
    download: async (url, fileName) => {
      calls.push(`download:${url}:${fileName}`);
      return 'file:///cache/x.pdf';
    },
    share: async (uri) => {
      calls.push(`share:${uri}`);
    },
    dispose: async (uri) => {
      calls.push(`dispose:${uri}`);
    },
  };
  return { ...base, ...overrides, calls };
}

describe('pdfFileName', () => {
  it('uses the serial number, made safe for a file name', () => {
    expect(pdfFileName('TR-000001')).toBe('TR-000001.pdf');
    expect(pdfFileName('TR 000/001')).toBe('TR-000-001.pdf');
  });
  it('is a plain word without a serial number, and never longer than 40 characters before the extension', () => {
    expect(pdfFileName(undefined)).toBe('document.pdf');
    expect(pdfFileName('')).toBe('document.pdf');
    expect(pdfFileName('../..//')).toBe('document.pdf');
    expect(pdfFileName('x'.repeat(100))).toBe(`${'x'.repeat(40)}.pdf`);
  });
});

describe('sharePdf', () => {
  it('asks for the link, downloads it once, shares the file and then removes it, in that order', async () => {
    const d = deps();
    await expect(sharePdf('media-1', 'TR-000001', d)).resolves.toBe('shared');
    expect(d.calls).toEqual(['available', 'link:media-1', 'download:https://files.example/signed:TR-000001.pdf', 'share:file:///cache/x.pdf', 'dispose:file:///cache/x.pdf']);
  });

  it('removes the file when the share sheet fails, and reports the failure', async () => {
    const d = deps({
      share: async () => {
        throw new Error('no app');
      },
    });
    await expect(sharePdf('m', undefined, d)).rejects.toThrow('no app');
    expect(d.calls.at(-1)).toBe('dispose:file:///cache/x.pdf');
  });

  it('asks for nothing on a phone that cannot share (no audited read, no download)', async () => {
    const d = deps({ available: async () => false });
    await expect(sharePdf('m', 'S', d)).resolves.toBe('unavailable');
    expect(d.calls).toEqual([]);
  });

  it('leaves nothing to remove when the link is refused or the download fails', async () => {
    const dispose = vi.fn();
    await expect(
      sharePdf('m', 'S', deps({ fetchLink: async () => Promise.reject(new Error('403')), dispose })),
    ).rejects.toThrow('403');
    await expect(
      sharePdf('m', 'S', deps({ download: async () => Promise.reject(new Error('expired')), dispose })),
    ).rejects.toThrow('expired');
    expect(dispose).not.toHaveBeenCalled();
  });

  it('asks for a new link on every call: the link is never kept', async () => {
    const fetchLink = vi.fn(async () => 'https://files.example/signed');
    const d = deps({ fetchLink });
    await sharePdf('m', 'S', d);
    await sharePdf('m', 'S', d);
    expect(fetchLink).toHaveBeenCalledTimes(2);
  });
});
