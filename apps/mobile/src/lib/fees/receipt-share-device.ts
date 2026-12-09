import { Directory, File, Paths } from 'expo-file-system';
import * as Sharing from 'expo-sharing';
import { Platform } from 'react-native';

import type { ReceiptShareDeps } from './receipt-share';
import { fetchReceiptPdf } from './requests';

/**
 * The device half of `receipt-share.ts`: the only code of the fees that touches the file system. The PDF lives in a folder of the
 * cache for as long as the share sheet is open and is deleted afterwards; it is never written to the documents folder, the
 * database or the key-value store. What a killed app left behind goes at the next start, at sign-out and when the session ends.
 */

const FOLDER = 'receipts-share';

/** Android hands the file to the chosen app through a content link after the chooser returns, so it is removed a little later. */
export const ANDROID_GRACE_MS = 30_000;

const folder = () => new Directory(Paths.cache, FOLDER);

/** Removals that wait for the grace period, by file uri: each takes its own file only. */
const pending = new Map<string, ReturnType<typeof setTimeout>>();

function cancelRemoval(uri: string): void {
  clearTimeout(pending.get(uri));
  pending.delete(uri);
}

function remove(uri: string): void {
  pending.delete(uri);
  try {
    const file = new File(uri);
    if (file.exists) file.delete();
  } catch {
    // See purgeSharedReceipts.
  }
}

/** Removes everything this feature ever left in the cache (a killed app, an interrupted share). Never throws. */
export function purgeSharedReceipts(): void {
  for (const uri of [...pending.keys()]) cancelRemoval(uri);
  try {
    const directory = folder();
    if (directory.exists) directory.delete();
  } catch {
    // A file that is still in use is removed the next time; there is nothing else to do and nothing to report.
  }
}

/** The system share sheet's own title, from the catalog. */
export function deviceReceiptShareDeps(dialogTitle: string): ReceiptShareDeps {
  return {
    available: () => Sharing.isAvailableAsync(),
    fetchPdf: fetchReceiptPdf,
    save: async (bytes, fileName) => {
      folder().create({ idempotent: true, intermediates: true });
      const file = new File(folder(), fileName);
      // The same receipt shared again within the grace period: the earlier removal must not take the new file.
      cancelRemoval(file.uri);
      file.create({ overwrite: true });
      await file.write(new Uint8Array(bytes));
      return file.uri;
    },
    share: (uri) => Sharing.shareAsync(uri, { mimeType: 'application/pdf', UTI: 'com.adobe.pdf', dialogTitle }),
    dispose: (uri) => {
      if (Platform.OS !== 'android') {
        remove(uri);
        return;
      }
      cancelRemoval(uri);
      pending.set(
        uri,
        setTimeout(() => remove(uri), ANDROID_GRACE_MS),
      );
    },
  };
}
