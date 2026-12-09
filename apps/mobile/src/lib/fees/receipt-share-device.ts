import * as Sharing from 'expo-sharing';

import { createShareCache } from '@/lib/media/share-cache';

import type { ReceiptShareDeps } from './receipt-share';
import { fetchReceiptPdf } from './requests';

/**
 * The device half of `receipt-share.ts`: the only code of the fees that touches the file system (through `lib/media/share-cache`).
 * The PDF lives in a folder of the cache for as long as the share needs it; it is never written to the documents folder, the
 * database or the key-value store.
 */

const cache = createShareCache('receipts-share');

/** Removes every receipt still in the cache (app start, sign-out, session end). Never throws. */
export function purgeSharedReceipts(): void {
  cache.purge();
}

/** The system share sheet's own title, from the catalog. */
export function deviceReceiptShareDeps(dialogTitle: string): ReceiptShareDeps {
  return {
    available: () => Sharing.isAvailableAsync(),
    fetchPdf: fetchReceiptPdf,
    save: async (bytes, fileName) => {
      const file = cache.fileFor(fileName);
      file.create({ overwrite: true });
      await file.write(new Uint8Array(bytes));
      return file.uri;
    },
    share: (uri) => Sharing.shareAsync(uri, { mimeType: 'application/pdf', UTI: 'com.adobe.pdf', dialogTitle }),
    dispose: (uri) => cache.dispose(uri),
  };
}
