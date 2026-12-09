/**
 * Handing a PDF to the system (save to Files, print, send), and nothing more. Pure orchestration (the device calls are injected),
 * so the order and the clean-up are tested:
 *
 * 1. a signed link is asked for only now (the API records every read) and is used for exactly one download;
 * 2. the file goes to a temporary place, with a name that names no person;
 * 3. the system's share sheet opens it;
 * 4. the temporary file is disposed of whatever happened, including a failed download or a failed share.
 *
 * Neither the link nor the file is kept: the link is never put in a query, a state, a log or a route, and the file is gone once
 * the sheet is closed (a leftover of a killed app is removed at the next start, at sign-out or when the session ends).
 */

export interface ShareDeps {
  /** A fresh signed link to the PDF of the media (an `ApiRequestError` when the API refuses). */
  fetchLink: (mediaId: string) => Promise<string>;
  /** Downloads the link to a temporary file and answers its local uri. */
  download: (url: string, fileName: string) => Promise<string>;
  /** Whether the device can share a file at all. */
  available: () => Promise<boolean>;
  /** Opens the system's share sheet for the local file; resolves when it is closed. */
  share: (uri: string) => Promise<void>;
  /** Removes the temporary file (called once after a download succeeded, in every case). */
  dispose: (uri: string) => void | Promise<void>;
}

export type ShareOutcome = 'shared' | 'unavailable';

/**
 * A file name for the share sheet: the document's serial number when it has one (letters, digits, dot, dash, underscore), else
 * a plain word. It never carries a name of a child, a class or a school.
 */
export function pdfFileName(serialNo: string | undefined | null): string {
  const base = (serialNo ?? '').replace(/[^A-Za-z0-9._-]+/g, '-').replace(/^[-.]+|[-.]+$/g, '').slice(0, 40);
  return `${base || 'document'}.pdf`;
}

export async function sharePdf(mediaId: string, serialNo: string | undefined | null, deps: ShareDeps): Promise<ShareOutcome> {
  // Whether sharing exists is asked first, so a device that cannot share never costs a download (or an audited read).
  if (!(await deps.available())) return 'unavailable';
  const url = await deps.fetchLink(mediaId);
  const uri = await deps.download(url, pdfFileName(serialNo));
  try {
    await deps.share(uri);
    return 'shared';
  } finally {
    await deps.dispose(uri);
  }
}
