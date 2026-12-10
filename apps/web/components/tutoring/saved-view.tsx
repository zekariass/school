"use client";

import { HeartIcon, SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { PageHeader } from "@/components/school/page-header";
import { TutorCard } from "@/components/tutor-directory/tutor-card";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { TutoringArea } from "./tutoring-area";
import { LoadAllSaved, useSavedTutors } from "./use-saved";

/**
 * "Saved": the tutors this adult saved, newest first, as the same cards as the search (a tutor who is not listed at the
 * moment is left out by the API and comes back when listed again). The heart on a card takes a tutor off the list. Memory only.
 */
export function SavedView() {
  return <TutoringArea>{() => <SavedList />}</TutoringArea>;
}

function SavedList() {
  const t = useTranslations("tutoring.saved");
  const problemText = useProblemText();
  const saved = useSavedTutors();
  const cards = (saved.data?.pages ?? []).flatMap((page) => page.items ?? []);

  return (
    <div className="flex flex-col gap-6" data-testid="saved-tutors">
      <LoadAllSaved />
      <PageHeader icon={HeartIcon} title={t("title")} description={t("subtitle")} />
      <section aria-label={t("title")} className="flex flex-col gap-3">
        {saved.isPending && !saved.isError ? <LoadingRows rows={3} /> : null}
        {saved.isError ? <ErrorNotice message={problemText(saved.error, t("loadFailed"))} onRetry={() => void saved.refetch()} /> : null}
        {saved.data && cards.length === 0 ? (
          <EmptyNotice
            icon={HeartIcon}
            action={
              <Button asChild variant="outline" className="min-h-11">
                <Link href="/tutor-directory">
                  <SearchIcon aria-hidden />
                  {t("find")}
                </Link>
              </Button>
            }
          >
            {t("empty")}
          </EmptyNotice>
        ) : null}
        {cards.length > 0 ? (
          <ul className="flex flex-col gap-3">
            {cards.map((card) => (
              <li key={card.tutorId}>
                <TutorCard card={card} />
              </li>
            ))}
          </ul>
        ) : null}
        <LoadMore hasMore={saved.hasNextPage} loading={saved.isFetchingNextPage} onClick={() => void saved.fetchNextPage()} />
      </section>
    </div>
  );
}
