import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";

/**
 * The calls of the certificate screens (D75). A certificate and a class sheet carry children's names: they are read into
 * TanStack memory only, under the `cert` root, with a short `gcTime`, and never keyed by a name, a text or a URL.
 */
type S = components["schemas"];

export type CertificateView = S["CertificateView"];
export type ClassCertificates = S["ClassCertificates"];
export type CertificateTemplate = S["CertificateTemplateView"];
export type CertificateArt = S["CertificateArtView"];
export type CertificateArtKind = CertificateArt["kind"];
export type CreateCertificateTemplate = S["CreateCertificateTemplate"];
export type UpdateCertificateTemplate = S["UpdateCertificateTemplate"];

const api = () => getBrowserApi();

/** How long a certificate or a sheet stays in memory after its screen is gone (three minutes). */
export const CERT_GC_MS = 3 * 60_000;

export const ck = {
  all: ["cert"] as const,
  /** `language` is the one asked for, or `auto` (the API's choice): a code, never text. */
  view: (schoolId: string, studentId: string, badgeId: string, language: string | undefined) => ["cert", schoolId, "view", studentId, badgeId, language ?? "auto"] as const,
  sheet: (schoolId: string, classId: string, badgeId: string, language: string | undefined) => ["cert", schoolId, "sheet", classId, badgeId, language ?? "auto"] as const,
  templates: (schoolId: string) => ["cert", schoolId, "templates"] as const,
  art: (schoolId: string) => ["cert", schoolId, "art"] as const,
  logo: (schoolId: string) => ["cert", schoolId, "logo"] as const,
  familiesSetting: (schoolId: string) => ["cert", schoolId, "families-setting"] as const,
};

/** The key of the setting that lets students and guardians print their own certificates (default off). */
export const FAMILIES_SETTING_KEY = "engagement.certificates.families_enabled";

export const fetchCertificate = async (schoolId: string, studentId: string, badgeId: string, language?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/students/{studentId}/badges/{badgeId}/certificate", {
      params: { path: { schoolId, studentId, badgeId }, query: language ? { language } : {} },
      cache: "no-store",
    }),
  );

export const fetchClassCertificates = async (schoolId: string, classId: string, badgeId: string, language?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/badges/{badgeId}/certificates", {
      params: { path: { schoolId, classId, badgeId }, query: language ? { language } : {} },
      cache: "no-store",
    }),
  );

export const fetchTemplates = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/certificates/templates", { params: { path: { schoolId } }, cache: "no-store" }));

/** `Idempotency-Key` allowed (the caller's `useSubmit` sends one). */
export const createTemplate = async (schoolId: string, body: CreateCertificateTemplate, idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/certificates/templates", {
      params: { path: { schoolId } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );

export const updateTemplate = async (schoolId: string, templateId: string, body: UpdateCertificateTemplate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/certificates/templates/{templateId}", { params: { path: { schoolId, templateId } }, body }));

export const fetchArt = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/certificates/art", { params: { path: { schoolId } }, cache: "no-store" }));

export const createArt = async (schoolId: string, body: S["CreateCertificateArt"], idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/certificates/art", {
      params: { path: { schoolId } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );

export const updateArt = async (schoolId: string, artId: string, body: S["UpdateCertificateArt"]) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/certificates/art/{artId}", { params: { path: { schoolId, artId } }, body }));

export const deleteArt = async (schoolId: string, artId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/certificates/art/{artId}", { params: { path: { schoolId, artId } } }));

/** The id of the school's logo (media), for the editor's preview; `null` when the school has none (a query function must never return `undefined`). Nothing else is kept. */
export async function fetchLogoId(slug: string): Promise<string | null> {
  const school = unwrap(await api().GET("/api/v1/schools/by-slug/{slug}", { params: { path: { slug } } }));
  return school.logo?.id ?? null;
}
