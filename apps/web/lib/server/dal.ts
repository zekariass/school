import "server-only";
import { cache } from "react";
import { notFound, redirect, unstable_rethrow } from "next/navigation";
import { connection } from "next/server";
import { getLocale } from "next-intl/server";
import type { components } from "@school/api-client";
import { SP, schoolAccess } from "@/lib/school/access";
import { createServerApi } from "./api";
import { getAccessToken, getRefreshToken } from "./session";
import { offersLessonPlans } from "@/lib/lesson-plans/access";
import { isWorkspaceMembership } from "@/lib/post-sign-in";

export type Me = components["schemas"]["MeResponse"];
export type SchoolSummary = components["schemas"]["SchoolSummary"];
export type CountryConfig = components["schemas"]["CountryConfig"];

export type SessionResult =
  | { status: "ok"; me: Me }
  /** No token, or the API rejected it (expired, revoked, account inactive). */
  | { status: "unauthenticated" }
  /** The API could not be reached or failed: not the user's fault. */
  | { status: "unavailable" };

/**
 * The signed-in user, from `GET /me` (the API is the authority). Memoized per
 * request with React `cache`, so layouts and pages can all ask.
 *
 * Read cookies only inside <Suspense> (cacheComponents): call this from a child
 * of a Suspense boundary, never at the top of a layout.
 */
export const getSession = cache(async (): Promise<SessionResult> => {
  // Outside the try: reading cookies is what makes this render dynamic, and
  // Next signals that by throwing, which must not be swallowed.
  if (!(await getAccessToken())) {
    // No access token but a refresh token: the proxy's refresh failed transiently
    // (API down), so the session may be fine. Don't sign anyone out for that.
    return (await getRefreshToken()) ? { status: "unavailable" } : { status: "unauthenticated" };
  }
  // Per-user data from the API must never be part of a (runtime) prerender.
  await connection();
  try {
    const api = await createServerApi();
    const { data, response } = await api.GET("/api/v1/me");
    if (data) return { status: "ok", me: data };
    if (response.status === 401) return { status: "unauthenticated" };
    return { status: "unavailable" };
  } catch (error) {
    unstable_rethrow(error);
    return { status: "unavailable" };
  }
});

/** Where invalid sessions go: clears the stale cookies, then shows sign-in. */
async function signInRedirect(): Promise<never> {
  const locale = await getLocale();
  redirect(`/api/auth/expired?locale=${encodeURIComponent(locale)}`);
}

/**
 * The signed-in user, or a redirect to sign-in. An unreachable API throws, so the
 * nearest error boundary offers a retry instead of bouncing users to sign-in.
 */
export async function requireSession(): Promise<Me> {
  const session = await getSession();
  if (session.status === "ok") return session.me;
  if (session.status === "unauthenticated") return signInRedirect();
  throw new Error("The School API is unavailable.");
}

/**
 * The school behind a workspace slug, for a caller who can read it. Unknown slugs
 * and schools the caller may not read are both 404 (the API answers the same),
 * so URLs reveal nothing about which schools exist.
 */
export const getSchoolBySlug = cache(async (slug: string): Promise<SchoolSummary> => {
  await connection();
  const api = await createServerApi();
  let result;
  try {
    result = await api.GET("/api/v1/schools/by-slug/{slug}", { params: { path: { slug } } });
  } catch (error) {
    unstable_rethrow(error);
    throw new Error("The School API is unavailable.");
  }
  if (result.data) return result.data;
  if (result.response.status === 401) return signInRedirect();
  if (result.response.status === 404 || result.response.status === 403) notFound();
  throw new Error("The School API is unavailable.");
});

/** The school a workspace page shows: what the layout, dashboard and client components need. */
export interface WorkspaceSchool {
  id: string;
  slug: string;
  name: string;
  logo?: SchoolSummary["logo"];
  /** The school's own IANA zone: school dates and times are shown in it (D42). */
  timezone: string;
  /** Default calendar of the school (an API calendar code). */
  defaultCalendarCode: string;
  /** The school's country: its calendars, languages and calling code. */
  country: CountryConfig;
}

/**
 * The school behind a workspace slug for the signed-in user. People who may read the
 * school (`school.read`) get it from `GET /schools/by-slug` (unknown or forbidden is
 * 404). Teachers and other members have no `school.read`, so for them the id, name and
 * slug come from their `memberships` in `GET /me`. No membership and no grant: 404.
 */
export const getWorkspaceSchool = cache(async (slug: string): Promise<WorkspaceSchool> => {
  const me = await requireSession();
  const access = schoolAccess(me, slug);
  if (access.permissions.has(SP.read)) return getSchoolBySlug(slug);
  // Only a teacher or staff membership opens the workspace; a parent or a student of this school gets the same 404 as a stranger.
  const membership = me.memberships.find((m) => m.schoolSlug === slug && isWorkspaceMembership(m.type));
  if (!membership) notFound();
  // `/me` sends the configuration of every membership's country next to the memberships.
  const country = me.countries.find((c) => c.code === membership.countryCode);
  if (!country) throw new Error("The School API is unavailable.");
  return {
    id: membership.schoolId,
    slug: membership.schoolSlug,
    name: membership.schoolName,
    timezone: membership.timezone,
    defaultCalendarCode: country.defaultCalendarCode,
    country,
  };
});

/**
 * Whether the school has the timetable switched on, for the workspace menu (the feature ships off). Any failure (the API
 * down, a school that does not answer) is "no menu item": the menu must never break the workspace, and the pages ask again.
 */
export const getTimetableEnabled = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/timetable/capabilities", { params: { path: { schoolId } } });
    return data?.enabled === true;
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/**
 * Whether the workspace menu offers lesson plans: the school has them on and the API says the caller can do something with them
 * (the feature ships off: `enabled` is false; anybody who is not staff gets 404). Any failure is "no menu item".
 */
export const getLessonPlansMenu = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/lesson-plans/capabilities", { params: { path: { schoolId } } });
    return offersLessonPlans(data);
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/**
 * Whether the school has the digital library switched on, for the workspace menu (the feature ships off: the API answers 403
 * `library.feature_disabled` and no capabilities). Any failure is "no menu item", like the timetable's.
 */
export const getLibraryEnabled = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/library/capabilities", { params: { path: { schoolId } } });
    return data !== undefined;
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/**
 * Whether the school has grading switched on and the caller manages it, for the workspace menu (the feature ships off: the API
 * answers 403 `grading.feature_disabled` or `enabled: false`). Any failure is "no menu item".
 */
export const getGradingManageEnabled = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/grading/capabilities", { params: { path: { schoolId } } });
    return data !== undefined && data.enabled && data.canManage;
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/**
 * Whether the question banks of online exams are open to this person, for the workspace menu (the feature ships off: the
 * capabilities say so). Any failure is "no menu item".
 */
export const getQuestionBanksEnabled = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/exams/capabilities", { params: { path: { schoolId } } });
    return data?.questionBanks === true;
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/**
 * Whether the school has report cards switched on, for the workspace menu (the feature ships off: the capabilities say
 * `enabled: false`). Any failure is "no menu item".
 */
export const getReportCardsEnabled = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/documents/capabilities", { params: { path: { schoolId } } });
    return data?.enabled === true;
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/**
 * Whether the school has the curriculum switched on, for the workspace menu (the feature ships off: `enabled` is false and
 * other calls answer 403 `curriculum.feature_disabled`). Any failure is "no menu item".
 */
export const getCurriculumEnabled = cache(async (schoolId: string): Promise<boolean> => {
  await connection();
  try {
    const api = await createServerApi();
    const { data } = await api.GET("/api/v1/schools/{schoolId}/curriculum/capabilities", { params: { path: { schoolId } } });
    return data?.enabled === true;
  } catch (error) {
    unstable_rethrow(error);
    return false;
  }
});

/** Permission codes the user holds at any scope. */
export function permissionsOf(me: Me): Set<string> {
  return new Set(me.scopes.flatMap((s) => s.permissions));
}
