import { describe, expect, it, vi } from 'vitest';

import { receiptFileName, shareReceipt, type ReceiptShareDeps } from './receipt-share';

function deps(patch: Partial<ReceiptShareDeps> = {}) {
  const calls: string[] = [];
  const all: ReceiptShareDeps = {
    available: async () => true,
    fetchPdf: async (id) => {
      calls.push(`fetch ${id}`);
      return new ArrayBuffer(4);
    },
    save: async (_bytes, fileName) => {
      calls.push(`save ${fileName}`);
      return `file:///cache/${fileName}`;
    },
    share: async (uri) => {
      calls.push(`share ${uri}`);
    },
    dispose: (uri) => {
      calls.push(`dispose ${uri}`);
    },
    ...patch,
  };
  return { calls, all };
}

describe('sharing the PDF of a receipt', () => {
  it('fetches, saves under the receipt number, shares and removes the file', async () => {
    const { calls, all } = deps();
    await expect(shareReceipt('r1', 'RCT-2026-000007', all)).resolves.toBe('shared');
    expect(calls).toEqual([
      'fetch r1',
      'save receipt-RCT-2026-000007.pdf',
      'share file:///cache/receipt-RCT-2026-000007.pdf',
      'dispose file:///cache/receipt-RCT-2026-000007.pdf',
    ]);
  });

  it('removes the file when the share sheet fails', async () => {
    const { calls, all } = deps({ share: vi.fn().mockRejectedValue(new Error('closed')) });
    await expect(shareReceipt('r1', 'RCT-1', all)).rejects.toThrow('closed');
    expect(calls.at(-1)).toBe('dispose file:///cache/receipt-RCT-1.pdf');
  });

  it('downloads nothing on a device that cannot share, and writes nothing when the API refuses', async () => {
    const none = deps({ available: async () => false });
    await expect(shareReceipt('r1', 'RCT-1', none.all)).resolves.toBe('unavailable');
    expect(none.calls).toEqual([]);

    const refused = deps({ fetchPdf: vi.fn().mockRejectedValue(new Error('404')) });
    await expect(shareReceipt('r1', 'RCT-1', refused.all)).rejects.toThrow('404');
    expect(refused.calls).toEqual([]);
  });

  it('keeps a file name to letters, digits and dashes', () => {
    expect(receiptFileName('../../Abel Bekele')).toBe('receipt-AbelBekele.pdf');
    expect(receiptFileName('')).toBe('receipt.pdf');
  });
});
