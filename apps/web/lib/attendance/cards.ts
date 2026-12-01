import type { components } from "@school/api-client";

/**
 * The printable sheet of attendance cards (M7e-b), pure parts. A card is a student's name next to the QR of their
 * credential. The QR payload is the bare token, shown by the API once: it lives only in the memory of the page that asked
 * for it (`IssuedCardsProvider`), is printed together with the name and is never kept (no URL, storage, TanStack data).
 */

type S = components["schemas"];

export interface CardEntry {
  studentId: string;
  /** Printed next to the QR, on the sheet only. */
  displayName: string;
  /** The bare token of the card's QR. A secret: memory only. */
  qrPayload: string;
  expiresAt: string;
}

/** What one "make cards" call produced, with where to go back to. */
export interface CardSheet {
  /** A title for the screen (a class's name, or the student's). It is not printed. */
  title: string;
  backPath: string;
  entries: CardEntry[];
  /** Students who already had a live card and were left alone. */
  skipped: number;
}

/** Cards per A4 page: ID-card size (85.6 x 54 mm), two columns by five rows. */
export const CARDS_PER_PAGE = 10;
export const CARDS_PER_ROW = 2;

/** The sheet for the API's answer to the class-sheet call. Entries without a token cannot be printed and are left out. */
export function sheetFromClassAnswer(answer: Pick<S["CredentialSheet"], "items" | "skipped">, context: { title: string; backPath: string }): CardSheet {
  return {
    title: context.title,
    backPath: context.backPath,
    entries: answer.items
      .filter((item) => item.qrPayload.trim() !== "")
      .map((item) => ({ studentId: item.studentId, displayName: item.displayName, qrPayload: item.qrPayload, expiresAt: item.expiresAt })),
    skipped: answer.skipped.length,
  };
}

/** The sheet of one just-issued card. */
export function sheetFromIssued(
  issued: Pick<S["IssuedAttendanceCredential"], "qrPayload" | "credential">,
  context: { studentId: string; displayName: string; backPath: string },
): CardSheet {
  return {
    title: context.displayName,
    backPath: context.backPath,
    entries: [{ studentId: context.studentId, displayName: context.displayName, qrPayload: issued.qrPayload, expiresAt: issued.credential.expiresAt }],
    skipped: 0,
  };
}

/** Splits the cards into A4 pages in the order the API gave (the class roll's). */
export function paginateCards<T>(entries: readonly T[], perPage: number = CARDS_PER_PAGE): T[][] {
  const pages: T[][] = [];
  for (let i = 0; i < entries.length; i += perPage) pages.push(entries.slice(i, i + perPage));
  return pages;
}

/** How many empty cells finish the last page (so the cut lines of the grid stay square). */
export function blankCells(count: number, perPage: number = CARDS_PER_PAGE): number {
  if (count <= 0) return 0;
  const rest = count % perPage;
  return rest === 0 ? 0 : perPage - rest;
}

/** The earliest expiry of the sheet, for the "valid until" line of the screen. */
export function earliestExpiry(entries: readonly Pick<CardEntry, "expiresAt">[]): string | null {
  let best: string | null = null;
  for (const e of entries) if (best === null || Date.parse(e.expiresAt) < Date.parse(best)) best = e.expiresAt;
  return best;
}

/** The sheet if it has cards to print, else null (the print page then says the cards are gone). */
export const printableSheet = (sheet: CardSheet | null | undefined): CardSheet | null => (sheet && sheet.entries.length > 0 ? sheet : null);

/**
 * The route the sheet's pages sit under: a sheet is only kept while the person stays on the print page, so anything else
 * (another page, a reload) drops it.
 */
export const CARDS_PRINT_SEGMENT = "attendance-cards/print";

export const isCardsPrintPath = (pathname: string): boolean => pathname.replace(/\/+$/, "").endsWith(`/${CARDS_PRINT_SEGMENT}`);

/** The request of the class-sheet call. Empty `studentIds` means every active student; the replace flag is sent only when on. */
export function sheetRequest(input: { ttlDays?: number; replaceExisting: boolean }): S["CredentialSheetRequest"] {
  return {
    ...(input.replaceExisting ? { replaceExisting: true } : {}),
    ...(input.ttlDays !== undefined ? { ttlDays: input.ttlDays } : {}),
  };
}
