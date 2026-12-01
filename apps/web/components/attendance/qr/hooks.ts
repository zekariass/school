"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useCallback } from "react";
import { useSchool } from "@/components/school/school-context";
import { fetchMethods, qk } from "@/lib/attendance/qr-queries";
import { qrProblemKind, type QrProblemKind } from "@/lib/attendance/qr";
import { errorMessage } from "@/lib/console/errors";
import { fetchClasses, sk } from "@/lib/school/queries";

/**
 * How attendance is taken at this school (`GET /attendance/methods`: any member who can see the school). `undefined`
 * data with no error shown means "not known (yet)": the buttons that need a method stay hidden until it is known.
 */
export function useMethods() {
  const { school } = useSchool();
  return useQuery({
    queryKey: qk.methods(school.id),
    queryFn: () => fetchMethods(school.id),
    staleTime: 60_000,
    retry: false,
  });
}

/** The classes this person leads, for deciding whether a student's card is theirs to manage (the API checks again). */
export function useLeadClassIds(enabled: boolean): ReadonlySet<string> {
  const { school } = useSchool();
  const classes = useQuery({
    queryKey: sk.classList(school.id, { mine: true, status: "ACTIVE", purpose: "lead" }),
    queryFn: () => fetchClasses(school.id, { mine: true, status: "ACTIVE" }, undefined, 100),
    enabled,
    staleTime: 5 * 60_000,
    retry: false,
  });
  const lead = new Set<string>();
  for (const c of classes.data?.items ?? []) if (c.myMembership === "TEACHER" && c.myTeacherRole === "LEAD") lead.add(c.id);
  return lead;
}

/** Problems that get one more sentence after the API's own detail (what to do next). */
const HINTED: ReadonlySet<QrProblemKind> = new Set(["closed", "changed", "notFound", "methodOff", "schoolInactive", "featureOff", "locked", "credentialExists", "rateLimited"]);

/** The API's localized detail, followed by a hint for the refusals the screens know how to continue from. */
export function useQrProblemText(): (error: unknown, fallback: string) => string {
  const t = useTranslations("school.attendanceQr.problems.hint");
  return useCallback(
    (error, fallback) => {
      const detail = errorMessage(error, fallback);
      const kind = qrProblemKind(error);
      if (!HINTED.has(kind)) return detail;
      const hint = t(kind as "closed");
      return detail.includes(hint) ? detail : `${detail} ${hint}`;
    },
    [t],
  );
}
