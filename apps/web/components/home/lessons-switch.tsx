"use client";

import { useQuery } from "@tanstack/react-query";
import { HouseIcon, VideoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { HOME_GC_MS, fetchFamilyRequests, hk } from "@/lib/home/queries";
import { FAMILY_LIST_HREF } from "@/lib/home/rules";
import { cn } from "@/lib/utils";

/**
 * Two pills at the top of My lessons: online lessons and home requests. Both lists are the family's own; a home request is not a
 * booking and has no payment, so they are two pages joined by this switch (My lessons stays lit in the tutors area for both).
 */
export function LessonsSwitch({ current }: { current: "online" | "home" }) {
  const t = useTranslations("home.switch");
  const items = [
    { key: "online", href: "/tutoring/lessons", icon: VideoIcon, label: t("online") },
    { key: "home", href: FAMILY_LIST_HREF, icon: HouseIcon, label: t("home") },
  ] as const;
  return (
    <nav aria-label={t("label")} data-testid="lessons-switch">
      <ul className="flex flex-wrap gap-1">
        {items.map((item) => (
          <li key={item.key}>
            <Link
              href={item.href}
              aria-current={current === item.key ? "page" : undefined}
              className={cn(
                "flex min-h-11 items-center gap-2 rounded-full px-4 text-[0.95rem] font-semibold transition-colors",
                current === item.key ? "bg-accent text-accent-foreground" : "text-muted-foreground hover:bg-muted hover:text-foreground",
              )}
            >
              <item.icon className={cn("size-5", current === item.key && "text-primary")} aria-hidden />
              {item.label}
            </Link>
          </li>
        ))}
      </ul>
    </nav>
  );
}

/**
 * The switch as My lessons shows it: only once the family has at least one home request (the API's own list answers; a country
 * with home lessons off answers 403 and the switch stays away). The way to a first request is the tutor's profile.
 */
export function OnlineLessonsSwitch() {
  const probe = useQuery({
    queryKey: hk.familyProbe,
    queryFn: () => fetchFamilyRequests(undefined, undefined, 1),
    gcTime: HOME_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  if (!probe.data || probe.data.items.length === 0) return null;
  return <LessonsSwitch current="online" />;
}
