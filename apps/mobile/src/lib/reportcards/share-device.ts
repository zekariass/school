import { File } from 'expo-file-system';
import * as Sharing from 'expo-sharing';

import { createShareCache } from '@/lib/media/share-cache';

import { fetchPdfLink } from './requests';
import type { ShareDeps } from './share';

/**
 * The device half of `share.ts`: the only code of report cards that touches the file system (through `lib/media/share-cache`). The
 * PDF lives in a folder of the cache for as long as the share needs it; it is never written to the documents folder, the database
 * or the key-value store.
 */

const cache = createShareCache('reportcards-share');

/** Removes every document still in the cache (app start, sign-out, session end). Never throws. */
export function purgeSharedFiles(): void {
  cache.purge();
}

/** The system share sheet's own title, from the catalog. */
export function deviceShareDeps(dialogTitle: string): ShareDeps {
  return {
    fetchLink: fetchPdfLink,
    available: () => Sharing.isAvailableAsync(),
    download: async (url, fileName) => {
      const file = await File.downloadFileAsync(url, cache.fileFor(fileName), { idempotent: true });
      return file.uri;
    },
    share: (uri) => Sharing.shareAsync(uri, { mimeType: 'application/pdf', UTI: 'com.adobe.pdf', dialogTitle }),
    dispose: (uri) => cache.dispose(uri),
  };
}
