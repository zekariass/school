import { Directory, Paths } from 'expo-file-system';
import * as Print from 'expo-print';
import * as Sharing from 'expo-sharing';

import { createShareCache } from '@/lib/media/share-cache';

import type { ImageDeps } from './images';
import { fetchPictureLink } from './requests';
import type { PrintDeps } from './share';

/**
 * The device half of `share.ts`: the only code of the certificates that touches the print service, the file system and the
 * share sheet. A PDF made by `expo-print` lands in the `Print` folder of the cache under a random name; it holds a child's
 * name, so it is removed as soon as the share is over (`dispose`), and what a killed app left behind is purged at the next start,
 * at sign-out and when the session ends. Nothing is ever written to the documents folder, the database or the key-value store.
 */

const cache = createShareCache('certificates-share');

/** Where `expo-print` writes its PDFs (`<cache>/Print`, both platforms). Only certificates use `expo-print` in this app. */
const printFolder = () => new Directory(Paths.cache, 'Print');

/** Removes every certificate PDF still in the cache. Never throws. */
export function purgeCertificateFiles(): void {
  cache.purge();
  try {
    const folder = printFolder();
    if (folder.exists) folder.delete();
  } catch {
    // A file that is still in use goes with the next purge; nothing else can be done and nothing is reported.
  }
}

export function devicePrintDeps(dialogTitle: string): PrintDeps {
  return {
    printHtml: ({ html, width, height, landscape }) =>
      Print.printAsync({
        html,
        width,
        height,
        orientation: landscape ? Print.Orientation.landscape : Print.Orientation.portrait,
      }),
    toPdf: async ({ html, width, height }) => (await Print.printToFileAsync({ html, width, height })).uri,
    available: () => Sharing.isAvailableAsync(),
    share: (uri) => Sharing.shareAsync(uri, { mimeType: 'application/pdf', UTI: 'com.adobe.pdf', dialogTitle }),
    dispose: (uri) => cache.dispose(uri),
  };
}

const DOWNLOAD_TIMEOUT_MS = 30_000;

/** The bytes behind a signed link, in memory (never written to a file). A failure only drops that picture. */
async function downloadBytes(url: string): Promise<Uint8Array> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), DOWNLOAD_TIMEOUT_MS);
  try {
    const response = await fetch(url, { signal: controller.signal });
    if (!response.ok) throw new Error('picture');
    return new Uint8Array(await response.arrayBuffer());
  } finally {
    clearTimeout(timer);
  }
}

export const devicePictureDeps: ImageDeps = { link: fetchPictureLink, download: downloadBytes };
