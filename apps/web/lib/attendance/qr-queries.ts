import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { CardFilters, CredentialReason } from "./qr";
import { cardQuery } from "./qr";
import type { WireCode } from "./qr-codes";

/**
 * The calls of the QR check-in screens (M7e-b).
 *
 * Secrets: the answers of `issue*`, `reissue*`, `issueClassCards` and `fetchQrCodes` carry QR tokens or rotating codes.
 * They are returned to the caller's own memory and are never given to TanStack Query (use them from `useMutation` with
 * `gcTime: 0`, or from plain functions in a hook's state); every request is `no-store`. None of the credential calls
 * is idempotent on the API: never send an `Idempotency-Key` on them.
 */

type S = components["schemas"];

const api = () => getBrowserApi();

/**
 * Query keys, under the school's attendance root. Everything here is names of children or staff and the state of cards:
 * memory only, never persisted, never in a URL. The cards' tokens are never under a key.
 */
export const qk = {
  methods: (schoolId: string) => ["school", schoolId, "attendance", "qr", "methods"] as const,
  session: (schoolId: string, sessionId: string) => ["school", schoolId, "attendance", "qr", "session", sessionId] as const,
  studentCards: (schoolId: string, studentId: string) => ["school", schoolId, "attendance", "qr", "cards", "student", studentId] as const,
  staffCards: (schoolId: string, staffId: string) => ["school", schoolId, "attendance", "qr", "cards", "staff", staffId] as const,
  cardList: (schoolId: string, filters: CardFilters) => ["school", schoolId, "attendance", "qr", "cards", "list", cardQuery(filters)] as const,
  allCardLists: (schoolId: string) => ["school", schoolId, "attendance", "qr", "cards", "list"] as const,
  suspected: (schoolId: string) => ["school", schoolId, "attendance", "qr", "cards", "suspected"] as const,
};

export const CARD_PAGE = 30;

// --- methods ------------------------------------------------------------------------------------------------------

export const fetchMethods = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/attendance/methods", { params: { path: { schoolId } } }));

// --- rotating sessions --------------------------------------------------------------------------------------------

/** Opens a class code. `@Idempotent` on the API: the caller sends one key per submission (`useSubmit`). */
export const openClassSession = async (schoolId: string, classId: string, body: S["OpenClassQrSessionRequest"], idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/attendance/qr-sessions", {
      params: { path: { schoolId, classId } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );

export const openStaffSession = async (schoolId: string, body: S["OpenStaffQrSessionRequest"], idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/staff-attendance/qr-sessions", {
      params: { path: { schoolId } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );

export const fetchQrSession = async (schoolId: string, sessionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}", { params: { path: { schoolId, sessionId } }, cache: "no-store" }));

/** The codes of the current window and the ~10 minutes ahead. A secret: the caller keeps them in React state only. */
export async function fetchQrCodes(schoolId: string, sessionId: string): Promise<{ serverTime: string; rotationSeconds: number; codes: WireCode[] }> {
  const answer = unwrap(
    await api().GET("/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/codes", {
      params: { path: { schoolId, sessionId } },
      cache: "no-store",
    }),
  );
  return { serverTime: answer.serverTime, rotationSeconds: answer.rotationSeconds ?? 0, codes: answer.codes.map((c) => ({ startsAt: c.startsAt, endsAt: c.endsAt, payload: c.payload })) };
}

export const closeQrSession = async (schoolId: string, sessionId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/close", { params: { path: { schoolId, sessionId } } }));

/** Takes one accepted check-in off the roll. 409 `attendance.checkin_changed` when the mark was changed meanwhile. */
export const removeQrEntry = async (schoolId: string, sessionId: string, checkinId: string) =>
  unwrap(await api().DELETE("/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/check-ins/{checkinId}", { params: { path: { schoolId, sessionId, checkinId } } }));

// --- cards (credentials) ------------------------------------------------------------------------------------------

export const fetchStudentCards = async (schoolId: string, studentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials", { params: { path: { schoolId, studentId } }, cache: "no-store" }));

export const fetchStaffCards = async (schoolId: string, staffId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials", { params: { path: { schoolId, staffId } }, cache: "no-store" }));

export type CardSubject = { kind: "STUDENT" | "STAFF"; id: string };

/** Issues a card. The answer carries `qrPayload` once. */
export async function issueCard(schoolId: string, subject: CardSubject, ttlDays: number | undefined) {
  const body = ttlDays !== undefined ? { ttlDays } : {};
  return subject.kind === "STUDENT"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials", { params: { path: { schoolId, studentId: subject.id } }, body, cache: "no-store" }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials", { params: { path: { schoolId, staffId: subject.id } }, body, cache: "no-store" }));
}

/** Replaces the live card: it is revoked with the reason and a new one is issued. The answer carries `qrPayload` once. */
export async function reissueCard(schoolId: string, subject: CardSubject, reason: Exclude<CredentialReason, "LEFT_SCHOOL">, ttlDays: number | undefined) {
  const body = { reason, ...(ttlDays !== undefined ? { ttlDays } : {}) };
  return subject.kind === "STUDENT"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials/reissue", { params: { path: { schoolId, studentId: subject.id } }, body, cache: "no-store" }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials/reissue", { params: { path: { schoolId, staffId: subject.id } }, body, cache: "no-store" }));
}

export async function revokeCard(schoolId: string, subject: CardSubject, reason: CredentialReason) {
  return subject.kind === "STUDENT"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials/revoke", { params: { path: { schoolId, studentId: subject.id } }, body: { reason } }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials/revoke", { params: { path: { schoolId, staffId: subject.id } }, body: { reason } }));
}

/** The cards of a class: every ACTIVE student without a live card gets one. Every `qrPayload` is in this answer only. */
export async function issueClassCards(schoolId: string, classId: string, body: S["CredentialSheetRequest"]) {
  return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/attendance-credentials", { params: { path: { schoolId, classId } }, body, cache: "no-store" }));
}

export const fetchCardList = async (schoolId: string, filters: CardFilters, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/attendance/credentials", {
      params: { path: { schoolId }, query: { ...cardQuery(filters), cursor, limit: CARD_PAGE } },
      cache: "no-store",
    }),
  );

/** How many live cards carry the SUSPECTED_COPY alert (one row is enough to know there is one; the list pages the rest). */
export const fetchSuspectedFirst = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/attendance/credentials", { params: { path: { schoolId }, query: { suspectedCopy: true, state: "LIVE", limit: 1 } }, cache: "no-store" }));
