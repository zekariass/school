import type { components } from "@school/api-client";

/**
 * ID cards (M35 web), pure parts: the cards and what a person may do with one, the reasons, the batch request and the
 * printable sheet. A card's QR is the attendance credential: the API shows its token **once** (the issue and batch
 * answers). It lives in the memory of the page that asked (`IssuedIdCardsProvider`), is drawn in the browser and printed
 * with the card, and is never kept (no URL, storage, TanStack data or log). Everything else on a card (state, dates,
 * number, photo) can be read again, and is what a student or a guardian sees: never a QR.
 */

type S = components["schemas"];

export type IdCard = S["IdCardView"];
export type IdCardTemplate = S["IdCardTemplateView"];
export type IssuedIdCard = S["IssuedIdCard"];
export type IdCardBatch = S["IdCardSheet"];
export type CardSubjectType = IdCard["subjectType"];

export const CARD_STATES = ["ACTIVE", "EXPIRED", "REPLACED", "REVOKED"] as const;
export type CardState = (typeof CARD_STATES)[number];

export const isCardState = (value: string): value is CardState => (CARD_STATES as readonly string[]).includes(value);

/** A card that works at the scanner today. */
export const isLiveCard = (card: Pick<IdCard, "state">): boolean => card.state === "ACTIVE";

/** The card a person has now (the API lists newest first), if any. */
export const liveCard = (cards: readonly IdCard[] | undefined): IdCard | undefined => cards?.find(isLiveCard);

/** The newest card to describe: the live one, else the latest of any state. */
export const latestCard = (cards: readonly IdCard[] | undefined): IdCard | undefined => liveCard(cards) ?? cards?.[0];

/** Reasons the person at the desk can give to replace a card (the API also knows LEFT_SCHOOL and TRANSFERRED, which only the system sets). */
export const REISSUE_REASONS = ["LOST", "DAMAGED", "REPLACED", "SUSPECTED_COPY", "OTHER"] as const;
export const REVOKE_REASONS = ["LOST", "DAMAGED", "SUSPECTED_COPY", "OTHER"] as const;
export type CardReason = (typeof REISSUE_REASONS)[number];

/** The words for an end reason shown on a card (also the system's: left the school, transferred). */
export const END_REASONS = ["LOST", "DAMAGED", "REPLACED", "LEFT_SCHOOL", "TRANSFERRED", "SUSPECTED_COPY", "OTHER"] as const;
export type EndReason = (typeof END_REASONS)[number];
export const isEndReason = (value: string | undefined): value is EndReason => !!value && (END_REASONS as readonly string[]).includes(value);

/** What the card's person can be given a new card for: only an ACTIVE or PENDING student (the API answers 409 `idcard.person_not_active`). */
export const canHaveCard = (status: string | undefined): boolean => status === undefined || status === "ACTIVE" || status === "PENDING";

/** The newest active template of the subject type, which is what the API picks when none is named. */
export function defaultTemplate(templates: readonly IdCardTemplate[] | undefined, subjectType: CardSubjectType): IdCardTemplate | undefined {
  return templates?.filter((t) => t.active && t.subjectType === subjectType).sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))[0];
}

// --- the batch -----------------------------------------------------------------------------------------------------

/** The API's limit of one batch. */
export const SHEET_MAX = 500;

export interface BatchForm {
  classId: string;
  templateId: string;
  replaceExisting: boolean;
}

export const EMPTY_BATCH: BatchForm = { classId: "", templateId: "", replaceExisting: false };

/** The batch request: the class's ACTIVE students; the template and the replace flag are sent only when set. A class is required. */
export function batchRequest(form: BatchForm): S["IdCardSheetRequest"] | null {
  if (!form.classId) return null;
  return {
    classId: form.classId,
    ...(form.templateId ? { templateId: form.templateId } : {}),
    ...(form.replaceExisting ? { replaceExisting: true } : {}),
  };
}

// --- the printable sheet -------------------------------------------------------------------------------------------

/** A card ready to print: the API's card data and, when the card has a QR, its token (a secret: memory only). */
export interface PrintEntry {
  card: IdCard;
  /** The bare token of the QR; absent when the template shows no QR. */
  qrPayload: string | null;
}

export interface CardSheet {
  /** A title for the screen (a class's name, or a person's). It is not printed. */
  title: string;
  backPath: string;
  entries: PrintEntry[];
  /** Students who already had a live card and were left alone. */
  skipped: number;
}

/** A card can be printed when it has what it shows: a card with a QR needs its token. */
export const isPrintable = (item: { card: Pick<IdCard, "hasQr">; qrPayload?: string | null }): boolean => !item.card.hasQr || (item.qrPayload ?? "").trim() !== "";

export function sheetFromBatch(answer: Pick<IdCardBatch, "items" | "skipped">, context: { title: string; backPath: string }): CardSheet {
  return {
    title: context.title,
    backPath: context.backPath,
    entries: answer.items.filter(isPrintable).map((item) => ({ card: item.card, qrPayload: item.card.hasQr ? (item.qrPayload ?? null) : null })),
    skipped: answer.skipped.length,
  };
}

export function sheetFromIssued(issued: Pick<IssuedIdCard, "card" | "qrPayload">, context: { title: string; backPath: string }): CardSheet {
  return {
    title: context.title,
    backPath: context.backPath,
    entries: isPrintable(issued) ? [{ card: issued.card, qrPayload: issued.card.hasQr ? (issued.qrPayload ?? null) : null }] : [],
    skipped: 0,
  };
}

/** The sheet if it has cards to print, else null (the print page then says the cards are gone). */
export const printableSheet = (sheet: CardSheet | null | undefined): CardSheet | null => (sheet && sheet.entries.length > 0 ? sheet : null);

/** The ids to tell the API were printed ("mark printed"): live cards only, each once. */
export const printedIds = (sheet: CardSheet): string[] => [...new Set(sheet.entries.filter((e) => isLiveCard(e.card)).map((e) => e.card.id))];

/** Cards per A4 page: ID-1 size (85.6 x 54 mm), two columns by five rows. */
export const CARDS_PER_PAGE = 10;

/** The route the print page sits under: a sheet is kept only while the person stays on it. */
export const ID_CARDS_PRINT_SEGMENT = "id-cards/print";
export const isIdCardsPrintPath = (pathname: string): boolean => pathname.replace(/\/+$/, "").endsWith(`/${ID_CARDS_PRINT_SEGMENT}`);

export const idCardsPath = (slug: string): string => `/s/${encodeURIComponent(slug)}/id-cards`;
export const idCardsPrintPath = (slug: string): string => `/s/${encodeURIComponent(slug)}/${ID_CARDS_PRINT_SEGMENT}`;
export const settingsPath = (slug: string): string => `/s/${encodeURIComponent(slug)}/settings`;
export const studentPagePath = (slug: string, studentId: string): string => `/s/${encodeURIComponent(slug)}/students/${studentId}`;

// --- the school's list -----------------------------------------------------------------------------------------------

export interface CardFilters {
  subjectType: "ALL" | CardSubjectType;
  state: "ALL" | CardState;
}

export const DEFAULT_CARD_FILTERS: CardFilters = { subjectType: "ALL", state: "ACTIVE" };

/** The query of `GET /id-cards` for the filters (only what is set). */
export function cardListQuery(filters: CardFilters): { subjectType?: CardSubjectType; state?: string } {
  return {
    ...(filters.subjectType !== "ALL" ? { subjectType: filters.subjectType } : {}),
    ...(filters.state !== "ALL" ? { state: filters.state } : {}),
  };
}

/** A live card that stops working within `days` days: worth a nudge to print a new one. */
export function endsSoon(card: Pick<IdCard, "state" | "validUntil">, today: string, days = 30): boolean {
  if (card.state !== "ACTIVE" || !card.validUntil) return false;
  const left = (Date.parse(`${card.validUntil}T00:00:00Z`) - Date.parse(`${today}T00:00:00Z`)) / 86_400_000;
  return Number.isFinite(left) && left <= days;
}
