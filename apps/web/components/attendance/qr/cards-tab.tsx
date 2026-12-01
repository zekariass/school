"use client";

import { useInfiniteQuery, useQuery, useQueryClient } from "@tanstack/react-query";
import { TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { DEFAULT_CARD_FILTERS, isSuspected, studentPath, type CardFilters, type CredentialView } from "@/lib/attendance/qr";
import { fetchCardList, fetchSuspectedFirst, qk, type CardSubject } from "@/lib/attendance/qr-queries";
import { SP } from "@/lib/school/access";
import { RequirePermission } from "@/components/school/require-permission";
import { RevokeCardDialog } from "./card-panel";
import { useMethods, useQrProblemText } from "./hooks";
import { LimitsNotice } from "./limits-notice";

/** Card lists are names and the state of cards (never a QR): kept in memory for a short time only. */
const CARDS_GC_MS = 5 * 60_000;

/**
 * The Cards tab of the attendance page (M7e-b), for credential managers: the possible-copy alerts first (live cards that two
 * scanners read within a minute), then every card of the school with its state. Revoking from here uses the same dialog as
 * the student's page. Issuing and replacing happen on the student's page or the class (where the QR can be printed).
 */
export function CardsTab() {
  const { school } = useSchool();
  return (
    <RequirePermission anyOf={[SP.attendanceCredentials]}>
      <CardsTabBody key={school.id} />
    </RequirePermission>
  );
}

function CardsTabBody() {
  const t = useTranslations("school.attendanceQr.cardsTab");
  const methods = useMethods();
  const [filters, setFilters] = useState<CardFilters>(DEFAULT_CARD_FILTERS);
  return (
    <div className="flex flex-col gap-6" data-testid="cards-tab">
      <div>
        <h2 className="text-lg font-bold">{t("title")}</h2>
        <p className="text-muted-foreground">{t("intro")}</p>
      </div>
      <LimitsNotice context="cards" methods={methods.data?.methods} />
      <SuspectedCopies />
      <section className="flex flex-col gap-3" aria-labelledby="cards-all">
        <h3 id="cards-all" className="sr-only">
          {t("title")}
        </h3>
        <div className="flex flex-wrap items-end gap-3">
          <SelectField
            className="w-44"
            label={t("kindLabel")}
            value={filters.kind}
            onChange={(v) => setFilters((f) => ({ ...f, kind: v as CardFilters["kind"] }))}
            options={(["ALL", "STUDENT", "STAFF"] as const).map((k) => ({ value: k, label: t(`kind.${k}`) }))}
          />
          <SelectField
            className="w-48"
            label={t("stateLabel")}
            value={filters.state}
            onChange={(v) => setFilters((f) => ({ ...f, state: v as CardFilters["state"] }))}
            options={(["LIVE", "EXPIRED", "REVOKED", "ALL"] as const).map((s) => ({ value: s, label: t(`state.${s}`) }))}
          />
        </div>
        <CardList filters={filters} />
      </section>
    </div>
  );
}

/** Live cards flagged as a possible copy: the school decides (revoke with the reason SUSPECTED_COPY); nothing is blocked. */
function SuspectedCopies() {
  const t = useTranslations("school.attendanceQr.cardsTab");
  const filters: CardFilters = { kind: "ALL", state: "LIVE", suspectedCopy: true };
  return (
    <section aria-labelledby="alerts-title" className="flex flex-col gap-3 rounded-2xl border border-warning/60 bg-warning/5 p-4" data-testid="suspected-alerts">
      <h3 id="alerts-title" className="flex items-center gap-2 text-lg font-bold">
        <TriangleAlertIcon className="size-5" aria-hidden />
        {t("alerts.title")}
      </h3>
      <p className="text-sm">{t("alerts.body")}</p>
      <CardList filters={filters} alerts />
    </section>
  );
}

function CardList({ filters, alerts = false }: { filters: CardFilters; alerts?: boolean }) {
  const t = useTranslations("school.attendanceQr.cardsTab");
  const { school } = useSchool();
  const problemText = useQrProblemText();
  const [revoking, setRevoking] = useState<CredentialView | null>(null);
  const queryClient = useQueryClient();
  const list = useInfiniteQuery({
    queryKey: qk.cardList(school.id, filters),
    queryFn: ({ pageParam }) => fetchCardList(school.id, filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    gcTime: CARDS_GC_MS,
    retry: false,
  });
  if (list.isPending) return <LoadingRows rows={alerts ? 1 : 3} />;
  if (list.isError) return <ErrorNotice message={problemText(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} />;
  const cards = list.data.pages.flatMap((p) => p.items);
  if (cards.length === 0) return <EmptyNotice>{alerts ? t("alerts.none") : t("empty")}</EmptyNotice>;
  const subject = (card: CredentialView): CardSubject | null =>
    card.subjectKind === "STUDENT" && card.studentId ? { kind: "STUDENT", id: card.studentId } : card.staffId ? { kind: "STAFF", id: card.staffId } : null;
  const target = revoking ? subject(revoking) : null;

  return (
    <>
      {alerts ? <p className="text-sm font-semibold">{t("alerts.count", { count: cards.length })}</p> : null}
      <ul className="flex flex-col gap-2" data-testid={alerts ? "alert-cards" : "card-list"}>
        {cards.map((card) => (
          <CardRow key={card.id} card={card} alert={alerts} slug={school.slug} onRevoke={() => setRevoking(card)} />
        ))}
      </ul>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()} />
      {revoking && target ? (
        <RevokeCardDialog
          subject={target}
          name={revoking.displayName}
          initialReason={alerts ? "SUSPECTED_COPY" : "LOST"}
          onClose={() => setRevoking(null)}
          onDone={() => {
            setRevoking(null);
            toast.success(t("revokedToast"));
            void queryClient.invalidateQueries({ queryKey: ["school", school.id, "attendance", "qr", "cards"] });
          }}
        />
      ) : null}
    </>
  );
}

function CardRow({ card, alert, slug, onRevoke }: { card: CredentialView; alert: boolean; slug: string; onRevoke: () => void }) {
  const t = useTranslations("school.attendanceQr.cardsTab");
  const tc = useTranslations("school.attendanceQr.card");
  const formatInstant = useFormatInstant();
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-2xl border bg-card p-3" data-testid={`card-row-${card.id}`}>
      <div className="min-w-0 flex-1">
        <p className="font-semibold break-words">{card.displayName}</p>
        <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
          <Badge variant={card.state === "LIVE" ? "default" : card.state === "REVOKED" ? "destructive" : "outline"}>{tc(`state.${card.state as "LIVE"}`)}</Badge>
          {card.subjectKind === "STAFF" ? <Badge variant="secondary">{t("staffTag")}</Badge> : null}
          <span>{tc("validUntil", { date: formatInstant(card.expiresAt) })}</span>
          <span>{card.lastUsedAt ? tc("lastUsed", { date: formatInstant(card.lastUsedAt) }) : tc("neverUsed")}</span>
          {isSuspected(card) && card.suspectedCopyAt ? <span className="font-medium text-foreground">{t("alerts.since", { date: formatInstant(card.suspectedCopyAt) })}</span> : null}
        </p>
      </div>
      <div className="flex flex-wrap gap-2">
        {card.subjectKind === "STUDENT" && card.studentId ? (
          <Button variant="outline" size="sm" className="min-h-11" asChild>
            <Link href={studentPath(slug, card.studentId)}>{t("openStudent")}</Link>
          </Button>
        ) : null}
        {card.state === "LIVE" ? (
          <Button variant={alert ? "default" : "outline"} size="sm" className="min-h-11" onClick={onRevoke} aria-label={t("revokeFor", { name: card.displayName })} data-testid={`revoke-${card.id}`}>
            {tc("revoke")}
          </Button>
        ) : null}
      </div>
    </li>
  );
}

/**
 * A small dot on the Cards tab when there is a card flagged as a possible copy. One cheap call, only for credential
 * managers; it shows nothing when the call fails.
 */
export function useSuspectedCount(enabled: boolean): number {
  const { school } = useSchool();
  const first = useQuery({
    queryKey: qk.suspected(school.id),
    queryFn: () => fetchSuspectedFirst(school.id),
    enabled,
    retry: false,
    staleTime: 60_000,
    gcTime: CARDS_GC_MS,
  });
  return first.data?.items.length ?? 0;
}
