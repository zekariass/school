"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ChevronRightIcon, HouseIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadMore } from "@/components/console/states";
import { useWhen } from "@/components/lessons/hooks";
import { useProblemText } from "@/components/tutors/shared";
import { Link } from "@/i18n/navigation";
import { hasProblemCode } from "@/lib/console/errors";
import { placeHref } from "@/lib/groups/places";
import { GROUPS_GC_MS, fetchPlaces, gk, type EnrolmentScope } from "@/lib/groups/queries";
import type { GroupPlace } from "@/lib/groups/types";
import { AreaLine, PlaceChip } from "./home-parts";

/**
 * The family's requests and places in HOME classes, under their group classes (same scopes: upcoming, past). A row names the class, the
 * child (first name), the tutor, the area and the state; the first session in the person's zone for an accepted place. No money, no
 * venue (it is read on the place's own page, on demand). While home tutorials are off the API answers 403 and the section is simply not
 * shown (nothing to wind down is hidden: ended places still answer).
 */
export function PlacesList({ scope }: { scope: EnrolmentScope }) {
  const t = useTranslations("groupClasses.home.list");
  const problemText = useProblemText();
  const query = useInfiniteQuery({
    queryKey: gk.places(scope),
    queryFn: ({ pageParam }) => fetchPlaces(scope, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: GROUPS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  if (query.isPending || (items.length === 0 && !query.isError)) return null;
  // home tutorials off or the person has none to show: the error of a switched-off feature is not worth a banner
  if (query.isError && (hasProblemCode(query.error, "tutoring.home_disabled") || hasProblemCode(query.error, "tutoring.group_classes_disabled"))) return null;
  if (query.isError && items.length === 0) return <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;
  return (
    <section aria-labelledby="home-places" className="flex flex-col gap-3" data-testid="places-section">
      <h2 id="home-places" className="flex items-center gap-2 text-lg font-semibold">
        <HouseIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      <ul className="flex flex-col gap-3" data-testid="places-list">
        {items.map((place) => (
          <PlaceRow key={place.id} place={place} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </section>
  );
}

export function PlaceRow({ place }: { place: GroupPlace }) {
  const t = useTranslations("groupClasses.home.list");
  const when = useWhen();
  const first = [...(place.sessions ?? [])].sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0))[0];
  return (
    <li className="flex flex-col gap-1 rounded-2xl border bg-card p-4" data-testid="place-list-row" data-status={place.status}>
      <Link href={placeHref(place.id ?? "")} className="flex flex-wrap items-center gap-3">
        <div className="min-w-0 flex-1">
          <p className="font-semibold break-words">{place.classTitle}</p>
          <p className="mt-0.5 text-sm text-muted-foreground">
            {t("with", { tutor: place.tutor?.displayName ?? "" })}
            {place.learner?.firstName ? ` · ${t("for", { name: place.learner.firstName })}` : ""}
          </p>
          <AreaLine area={place.area} className="mt-0.5" />
          {first?.startsAt && place.status === "ACCEPTED" ? <p className="mt-1 text-sm text-muted-foreground">{t("first", { when: when.range(first.startsAt, first.endsAt) })}</p> : null}
        </div>
        <PlaceChip status={place.status} />
        <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
      </Link>
    </li>
  );
}
