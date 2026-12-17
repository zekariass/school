import { Directory, File, Paths } from 'expo-file-system';
import { Platform } from 'react-native';

/**
 * A folder of the cache for files that exist only to be handed to the share sheet (a report card, a receipt). Each file is removed
 * on its own once its share is over; what a killed app left behind is purged at the next start, at sign-out and when the session
 * ends. Nothing here ever goes to the documents folder.
 */

/** Android hands the file to the chosen app through a content link after the chooser returns, so it is removed a little later. */
export const ANDROID_GRACE_MS = 30_000;

export function createShareCache(folderName: string) {
  const folder = () => new Directory(Paths.cache, folderName);
  /** Removals that wait for the grace period, by file uri: each takes its own file only. */
  const pending = new Map<string, ReturnType<typeof setTimeout>>();

  const cancel = (uri: string) => {
    clearTimeout(pending.get(uri));
    pending.delete(uri);
  };

  const remove = (uri: string) => {
    pending.delete(uri);
    try {
      const file = new File(uri);
      if (file.exists) file.delete();
    } catch {
      // A file that is still in use is removed by the next purge; there is nothing else to do and nothing to report.
    }
  };

  return {
    /** The place for a file about to be written. The same name shared again keeps the new file: its old removal is cancelled. */
    fileFor(fileName: string): File {
      folder().create({ idempotent: true, intermediates: true });
      const file = new File(folder(), fileName);
      cancel(file.uri);
      return file;
    },

    /** The share of this file is over. */
    dispose(uri: string): void {
      cancel(uri);
      if (Platform.OS !== 'android') {
        remove(uri);
        return;
      }
      pending.set(
        uri,
        setTimeout(() => remove(uri), ANDROID_GRACE_MS),
      );
    },

    /** Removes everything in the folder. Never throws. */
    purge(): void {
      for (const uri of [...pending.keys()]) cancel(uri);
      try {
        const directory = folder();
        if (directory.exists) directory.delete();
      } catch {
        // See remove.
      }
    },
  };
}
