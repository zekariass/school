"use client";

import { useQuery } from "@tanstack/react-query";
import { HouseIcon, UsersIcon, VideoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { GROUPS_GC_MS, gk, probeEnrolments } from "@/lib/groups/queries";
import { ENROLMENTS_HREF } from "@/lib/groups/rules";
import { HOME_GC_MS, fetchFamilyRequests, hk } from "@/lib/home/queries";
import { FAMILY_LIST_HREF } from "@/lib/home/rules";
import { cn } from "@/lib/utils";

/** Whether the family has a home request (the first page of the API's own list answers; a country with home lessons off answers 403). */
function useHomeProbe(): boolean {
  const probe = useQuery({
    queryKey: hk.familyProbe,
    queryFn: () => fetchFamilyRequests(undefined, undefined, 1),
    gcTime: HOME_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  return (probe.data?.items.length ?? 0) > 0;
}

/**
 * Whether the family has any group-class enrolment (one row of each scope). The API has no "group classes are on" flag to read first, so
 * a country with them off answers 403 once: that answer is kept for the query's life and not asked again on every mount (`retryOnMount: false`).
 */
function useGroupProbe(): boolean {
  const probe = useQuery({ queryKey: gk.probe, queryFn: probeEnrolments, gcTime: GROUPS_GC_MS, refetchOnWindowFocus: false, retry: false, retryOnMount: false });
  return probe.data === true;
}

/**
 * The pills at the top of the family's lessons: online lessons, group classes and home requests. Each is a page of its own (a home
 * request is not a booking and has no payment; a group enrolment has sessions), joined by this switch, and "My lessons" stays lit
 * in the tutors area for all of them. The page the person is on is always offered; another one only once the family has something there.
 */
export function LessonsSwitch({ current }: { current: "online" | "home" | "group" }) {
  const t = useTranslations("home.switch");
  const homeProbe = useHomeProbe();
  const groupProbe = useGroupProbe();
  const items = [
    { key: "online", href: "/tutoring/lessons", icon: VideoIcon, label: t("online"), show: true },
    { key: "group", href: ENROLMENTS_HREF, icon: UsersIcon, label: t("group"), show: current === "group" || groupProbe },
    { key: "home", href: FAMILY_LIST_HREF, icon: HouseIcon, label: t("home"), show: current === "home" || homeProbe },
  ] as const;
  return (
    <nav aria-label={t("label")} data-testid="lessons-switch">
      <ul className="flex flex-wrap gap-1">
        {items
          .filter((item) => item.show)
          .map((item) => (
            <li key={item.key}>
              <Link
                href={item.href}
                aria-current={current === item.key ? "page" : undefined}
                className={cn(
                  "flex min-h-11 items-center gap-2 rounded-md px-4 text-[0.95rem] transition-colors",
                  current === item.key ? "bg-primary-soft font-semibold text-brand" : "font-medium text-muted-foreground hover:bg-raised hover:text-foreground",
                )}
              >
                <item.icon className={cn("size-5", current === item.key && "text-brand")} aria-hidden />
                {item.label}
              </Link>
            </li>
          ))}
      </ul>
    </nav>
  );
}

/** The switch as My lessons shows it: only once the family has a home request or a group enrolment (else there is nothing to switch to). */
export function OnlineLessonsSwitch() {
  const home = useHomeProbe();
  const group = useGroupProbe();
  if (!home && !group) return null;
  return <LessonsSwitch current="online" />;
}
