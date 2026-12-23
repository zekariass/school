/**
 * Handing the certificates to the system, and nothing more. Pure orchestration (the device calls are injected), so the order and
 * the clean-up are tested:
 *
 * - **print**: the system's print dialog opens on the HTML (a preview on iOS and Android, where the person can also save a PDF).
 *   A person who closes the dialog without printing is not an error (iOS rejects the promise then), so it is never shown as one.
 * - **share as PDF**: whether sharing exists is asked first (so a device that cannot share never renders a PDF), the PDF is made
 *   in a temporary file, the system's share sheet opens it, and the file is **disposed of whatever happened**, including a
 *   failed share.
 *
 * The HTML and the file hold a child's name: neither is kept, logged or put in a route.
 */

export interface PrintJob {
  html: string;
  /** The sheet in points (72 per inch), from the template's page size and orientation. */
  width: number;
  height: number;
  landscape: boolean;
}

export interface PrintDeps {
  /** Opens the print dialog; resolves when printing started or the dialog was closed. */
  printHtml: (job: PrintJob) => Promise<void>;
  /** Renders the HTML to a temporary PDF and answers its local uri. */
  toPdf: (job: PrintJob) => Promise<string>;
  /** Whether the device can share a file at all. */
  available: () => Promise<boolean>;
  /** Opens the system's share sheet for the local file; resolves when it is closed. */
  share: (uri: string) => Promise<void>;
  /** Removes the temporary file (called once after the PDF was made, in every case). */
  dispose: (uri: string) => void | Promise<void>;
}

export type PrintOutcome = 'dialog-closed';
export type ShareOutcome = 'shared' | 'unavailable';

export async function printCertificates(job: PrintJob, deps: PrintDeps): Promise<PrintOutcome> {
  try {
    await deps.printHtml(job);
  } catch {
    // iOS rejects when the dialog is closed without printing; a failure of the print service itself looks the same. Neither
    // changes anything on the phone, and the person can simply press Print again.
  }
  return 'dialog-closed';
}

export async function sharePdf(job: PrintJob, deps: PrintDeps): Promise<ShareOutcome> {
  if (!(await deps.available())) return 'unavailable';
  const uri = await deps.toPdf(job);
  try {
    await deps.share(uri);
    return 'shared';
  } finally {
    await deps.dispose(uri);
  }
}
