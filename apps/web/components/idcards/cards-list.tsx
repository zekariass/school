"use client";

import { useInfiniteQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatDate } from "@/components/calendar-preference";
import { useDisplayPlace } from "@/components/display-context";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { MediaImage } from "@/components/media/media-image";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { localDateIn } from "@/lib/attendance/dates";
import { errorMessage } from "@/lib/console/errors";
import { CARD_STATES, DEFAULT_CARD_FILTERS, endsSoon, isLiveCard, studentPagePath, type CardFilters, type IdCard } from "@/lib/idcards/cards";
import { fetchCardList, ik, IDCARDS_GC_MS, type CardSubject } from "@/lib/idcards/queries";
import { RevokeIdCardDialog } from "./card-dialogs";

/** Every card of the school with its state (never a QR). Revoking here uses the same dialog as the student's page. */
export function CardsList() {
  const t = useTranslations("school.idcards.list");
  const { school } = useSchool();
  const [filters, setFilters] = useState<CardFilters>(DEFAULT_CARD_FILTERS);
  const [revoking, setRevoking] = useState<IdCard | null>(null);
  const queryClient = useQueryClient();
  const list = useInfiniteQuery({
    queryKey: ik.list(school.id, filters),
    queryFn: ({ pageParam }) => fetchCardList(school.id, filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    gcTime: IDCARDS_GC_MS,
    retry: false,
  });
  const subject = (card: IdCard): CardSubject | null => (card.subjectType === "STUDENT" && card.studentId ? { kind: "STUDENT", id: card.studentId } : card.staffId ? { kind: "STAFF", id: card.staffId } : null);
  const target = revoking ? subject(revoking) : null;
  const cards = list.data?.pages.flatMap((p) => p.items) ?? [];

  return (
    <section className="flex flex-col gap-4" aria-labelledby="idcards-list-title" data-testid="idcards-list">
      <div>
        <h2 id="idcards-list-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        <p className="text-muted-foreground">{t("intro")}</p>
      </div>
      <div className="flex flex-wrap items-end gap-3">
        <SelectField
          className="w-44"
          label={t("kindLabel")}
          value={filters.subjectType}
          onChange={(v) => setFilters((f) => ({ ...f, subjectType: v as CardFilters["subjectType"] }))}
          options={(["ALL", "STUDENT", "STAFF"] as const).map((k) => ({ value: k, label: t(`kind.${k}`) }))}
        />
        <SelectField
          className="w-48"
          label={t("stateLabel")}
          value={filters.state}
          onChange={(v) => setFilters((f) => ({ ...f, state: v as CardFilters["state"] }))}
          options={[...CARD_STATES, "ALL" as const].map((s) => ({ value: s, label: t(`state.${s}`) }))}
        />
      </div>
      {list.isPending ? (
        <LoadingRows rows={3} />
      ) : list.isError ? (
        <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} />
      ) : cards.length === 0 ? (
        <EmptyNotice>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2" data-testid="idcards-rows">
          {cards.map((card) => (
            <CardRow key={card.id} card={card} slug={school.slug} onRevoke={() => setRevoking(card)} />
          ))}
        </ul>
      )}
      {list.isSuccess ? <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()} /> : null}
      {revoking && target ? (
        <RevokeIdCardDialog
          subject={target}
          name={revoking.displayName}
          onClose={() => setRevoking(null)}
          onDone={() => {
            setRevoking(null);
            toast.success(t("revokedToast"));
            void queryClient.invalidateQueries({ queryKey: ik.allLists(school.id) });
            if (revoking.studentId) void queryClient.invalidateQueries({ queryKey: ik.studentCards(school.id, revoking.studentId) });
          }}
        />
      ) : null}
    </section>
  );
}

function CardRow({ card, slug, onRevoke }: { card: IdCard; slug: string; onRevoke: () => void }) {
  const t = useTranslations("school.idcards.list");
  const tc = useTranslations("school.idcards.card");
  const formatDate = useFormatDate();
  const { school } = useSchool();
  const zone = useDisplayPlace()?.timeZone ?? school.timezone;
  const [today] = useState(() => localDateIn(zone, new Date()));
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-2xl border bg-card p-3" data-testid={`idcard-row-${card.id}`}>
      <MediaImage
        mediaId={card.photoMediaId}
        variant="THUMB"
        alt=""
        width={40}
        height={50}
        className="h-[50px] w-[40px] shrink-0 rounded-md object-cover"
        fallback={<span aria-hidden className="block h-[50px] w-[40px] shrink-0 rounded-md bg-muted" />}
      />
      <div className="min-w-0 flex-1">
        <p className="font-semibold break-words">{card.displayName}</p>
        <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
          <Badge variant={card.state === "ACTIVE" ? "default" : card.state === "REVOKED" ? "destructive" : "outline"}>{tc(`state.${card.state as "ACTIVE"}`)}</Badge>
          {card.subjectType === "STAFF" ? <Badge variant="secondary">{t("staffTag")}</Badge> : null}
          <span className="font-mono">{card.cardNo}</span>
          {card.studentNumber ? <span className="font-mono">{card.studentNumber}</span> : null}
          {card.validUntil ? <span>{tc("validUntil", { date: formatDate(card.validUntil) })}</span> : null}
          {endsSoon(card, today) ? <Badge variant="secondary">{t("endsSoon")}</Badge> : null}
          <span>{card.printedAt ? t("printed") : t("notPrinted")}</span>
        </p>
      </div>
      <div className="flex flex-wrap gap-2">
        {card.subjectType === "STUDENT" && card.studentId ? (
          <Button variant="outline" size="sm" className="min-h-11" asChild>
            <Link href={studentPagePath(slug, card.studentId)}>{t("openStudent")}</Link>
          </Button>
        ) : null}
        {isLiveCard(card) ? (
          <Button variant="outline" size="sm" className="min-h-11 text-destructive" onClick={onRevoke} aria-label={t("revokeFor", { name: card.displayName })} data-testid={`idcard-revoke-${card.id}`}>
            {tc("revoke")}
          </Button>
        ) : null}
      </div>
    </li>
  );
}
