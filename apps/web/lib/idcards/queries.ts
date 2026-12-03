import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { cardListQuery, type CardFilters, type CardReason, type CardSubjectType } from "./cards";
import type { NumberFormatBody } from "./format";

/**
 * The calls of the student-number and ID-card screens (M35 web).
 *
 * Secrets: the answers of `issueCard`, `reissueCard` and `issueBatch` carry QR tokens. They go to the caller's own memory
 * and never to TanStack Query (use them from `useMutation({ gcTime: 0 })`); every request is `no-store`. None of the card
 * calls is idempotent on the API: never send an `Idempotency-Key` on them. Student numbers and names are children's data:
 * every query below is memory only with a short `gcTime`.
 */

type S = components["schemas"];

const api = () => getBrowserApi();

/** How long a read of numbers and cards stays in memory after its screen is gone (three minutes). */
export const IDCARDS_GC_MS = 3 * 60_000;

/** Query keys, all under the school's `idcards` root. Names, numbers and card states: never persisted, never in a URL. */
export const ik = {
  all: ["idcards"] as const,
  formats: (schoolId: string) => ["idcards", schoolId, "formats"] as const,
  preview: (schoolId: string, year: number, body: string) => ["idcards", schoolId, "preview", year, body] as const,
  templates: (schoolId: string) => ["idcards", schoolId, "templates"] as const,
  logo: (schoolId: string) => ["idcards", schoolId, "logo"] as const,
  availability: (schoolId: string) => ["idcards", schoolId, "availability"] as const,
  list: (schoolId: string, filters: CardFilters) => ["idcards", schoolId, "list", filters] as const,
  allLists: (schoolId: string) => ["idcards", schoolId, "list"] as const,
  studentCards: (schoolId: string, studentId: string) => ["idcards", schoolId, "student", studentId] as const,
  staffCards: (schoolId: string, staffId: string) => ["idcards", schoolId, "staff", staffId] as const,
  mine: ["idcards", "mine"] as const,
  child: (studentId: string) => ["idcards", "child", studentId] as const,
};

export const CARD_PAGE = 30;

// --- number formats -------------------------------------------------------------------------------------------------

export const fetchFormats = async (schoolId: string) => unwrap(await api().GET("/api/v1/schools/{schoolId}/student-number-formats", { params: { path: { schoolId } }, cache: "no-store" }));

/** Replaces the active format of the scope. `Idempotency-Key` allowed (the caller's `useSubmit` sends one). */
export const createFormat = async (schoolId: string, body: NumberFormatBody, idempotencyKey: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/student-number-formats", { params: { path: { schoolId } }, body, headers: { "Idempotency-Key": idempotencyKey } }));

export const previewFormat = async (schoolId: string, body: NumberFormatBody, year: number) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/student-number-formats/preview", { params: { path: { schoolId }, query: { year } }, body, cache: "no-store" }));

export const deactivateFormat = async (schoolId: string, formatId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/student-number-formats/{formatId}/deactivate", { params: { path: { schoolId, formatId } } }));

/** The dry run (the default) or the confirmed run. A person's number is in the answer's list only for a dry run's first 200. */
export const generateNumbers = async (schoolId: string, body: S["StudentNumberGenerationRequest"]) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/student-numbers/generation", { params: { path: { schoolId } }, body, cache: "no-store" }));

// --- templates ------------------------------------------------------------------------------------------------------

export const fetchTemplates = async (schoolId: string) => unwrap(await api().GET("/api/v1/schools/{schoolId}/id-card-templates", { params: { path: { schoolId } }, cache: "no-store" }));

export const createTemplate = async (schoolId: string, body: S["CreateIdCardTemplate"], idempotencyKey: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/id-card-templates", { params: { path: { schoolId } }, body, headers: { "Idempotency-Key": idempotencyKey } }));

export const updateTemplate = async (schoolId: string, templateId: string, body: S["UpdateIdCardTemplate"]) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/id-card-templates/{templateId}", { params: { path: { schoolId, templateId } }, body }));

/** The id of the school's logo (media), for the templates that show it; `undefined` when the school has none. Nothing else of the school is kept. */
export async function fetchLogoId(slug: string): Promise<string | undefined> {
  const school = unwrap(await api().GET("/api/v1/schools/by-slug/{slug}", { params: { path: { slug } } }));
  return school.logo?.id;
}

// --- cards ----------------------------------------------------------------------------------------------------------

export const fetchStudentCards = async (schoolId: string, studentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/students/{studentId}/id-cards", { params: { path: { schoolId, studentId } }, cache: "no-store" }));

export const fetchStaffCards = async (schoolId: string, staffId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/staff/{staffId}/id-cards", { params: { path: { schoolId, staffId } }, cache: "no-store" }));

export type CardSubject = { kind: CardSubjectType; id: string };

/** Issues a card. The answer carries `qrPayload` once. */
export async function issueCard(schoolId: string, subject: CardSubject, body: S["IssueIdCardRequest"]) {
  return subject.kind === "STUDENT"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/id-cards", { params: { path: { schoolId, studentId: subject.id } }, body, cache: "no-store" }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/staff/{staffId}/id-cards", { params: { path: { schoolId, staffId: subject.id } }, body, cache: "no-store" }));
}

/** Replaces the live card: it ends with the reason and a new one is issued. The answer carries `qrPayload` once. */
export async function reissueCard(schoolId: string, subject: CardSubject, body: { reason: CardReason; photoMediaId?: string; templateId?: string }) {
  return subject.kind === "STUDENT"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/id-cards/reissue", { params: { path: { schoolId, studentId: subject.id } }, body, cache: "no-store" }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/staff/{staffId}/id-cards/reissue", { params: { path: { schoolId, staffId: subject.id } }, body, cache: "no-store" }));
}

export async function revokeCard(schoolId: string, subject: CardSubject, reason: S["RevokeIdCardRequest"]["reason"]) {
  return subject.kind === "STUDENT"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/id-cards/revoke", { params: { path: { schoolId, studentId: subject.id } }, body: { reason } }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/staff/{staffId}/id-cards/revoke", { params: { path: { schoolId, staffId: subject.id } }, body: { reason } }));
}

/** Sets the photo of a live card (a READY ID_PHOTO media of this school), or removes it with `null`. */
export const setCardPhoto = async (schoolId: string, cardId: string, mediaId: string | null) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/id-cards/{cardId}/photo", { params: { path: { schoolId, cardId } }, body: mediaId ? { mediaId } : {} }));

/** A batch: the class's ACTIVE students without a live card get one. Every `qrPayload` is in this answer only. */
export const issueBatch = async (schoolId: string, body: S["IdCardSheetRequest"]) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/id-cards/sheet", { params: { path: { schoolId } }, body, cache: "no-store" }));

export const markPrinted = async (schoolId: string, cardIds: string[]) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/id-cards/printed", { params: { path: { schoolId } }, body: { cardIds } }));

export const fetchCardList = async (schoolId: string, filters: CardFilters, cursor?: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/id-cards", { params: { path: { schoolId }, query: { ...cardListQuery(filters), cursor, limit: CARD_PAGE } }, cache: "no-store" }));

// --- one's own and one's child's -----------------------------------------------------------------------------------

export const fetchMyCards = async () => unwrap(await api().GET("/api/v1/me/id-cards", { cache: "no-store" }));

export const fetchChildCards = async (studentId: string) => unwrap(await api().GET("/api/v1/me/children/{studentId}/id-cards", { params: { path: { studentId } }, cache: "no-store" }));

// --- the transferred status ---------------------------------------------------------------------------------------

export const markTransferred = async (schoolId: string, studentId: string, body: S["MarkTransferredRequest"]) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/mark-transferred", { params: { path: { schoolId, studentId } }, body }));

export const reinstateStudent = async (schoolId: string, studentId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/reinstate", { params: { path: { schoolId, studentId } } }));
