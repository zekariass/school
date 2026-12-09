/**
 * Handing the PDF of a receipt to the system (save to Files, print, send), and nothing more. Pure orchestration (the device calls
 * are injected), so the order and the clean-up are tested:
 *
 * 1. the PDF is asked for only on a tap, from the API, with the person's own session (the API records every print);
 * 2. it goes to a temporary place under the receipt's number: never a name of a person or a school;
 * 3. the system's share sheet opens it;
 * 4. the temporary file is disposed of whatever happened.
 *
 * Nothing is kept: the bytes are never put in a query, a state, a log or a route, and the file is gone once the sheet is closed.
 */

export interface ReceiptShareDeps {
  /** Whether the device can share a file at all. */
  available: () => Promise<boolean>;
  /** The PDF's bytes (an `ApiRequestError` when the API refuses). */
  fetchPdf: (receiptId: string) => Promise<ArrayBuffer>;
  /** Puts the bytes in a temporary file and answers its local uri. */
  save: (bytes: ArrayBuffer, fileName: string) => Promise<string>;
  /** Opens the system's share sheet for the local file; resolves when it is closed. */
  share: (uri: string) => Promise<void>;
  /** Removes the temporary file (called once after it was saved, in every case). */
  dispose: (uri: string) => void | Promise<void>;
}

export type ReceiptShareOutcome = 'shared' | 'unavailable';

export function receiptFileName(number: string): string {
  const safe = number.replace(/[^A-Za-z0-9-]+/g, '').slice(0, 40);
  return `receipt${safe ? `-${safe}` : ''}.pdf`;
}

export async function shareReceipt(receiptId: string, number: string, deps: ReceiptShareDeps): Promise<ReceiptShareOutcome> {
  // Asked first, so a device that cannot share never costs a download.
  if (!(await deps.available())) return 'unavailable';
  const bytes = await deps.fetchPdf(receiptId);
  const uri = await deps.save(bytes, receiptFileName(number));
  try {
    await deps.share(uri);
    return 'shared';
  } finally {
    await deps.dispose(uri);
  }
}
