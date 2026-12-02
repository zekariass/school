"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowRightLeftIcon, IdCardIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { MediaImage } from "@/components/media/media-image";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { isEndReason, type IdCard } from "@/lib/idcards/cards";
import { fetchChildCards, fetchMyCards, ik, IDCARDS_GC_MS } from "@/lib/idcards/queries";

/**
 * A card as the family, the student or a staff member sees it: the state, the number, the photo and the validity. Never a
 * QR: the API shows a card's token once, to the school that issues it, and the digital card has none. Photos are a small
 * rendition; nothing here is stored or put in an address.
 */
export function FamilyCard({ card, heading }: { card: IdCard; heading?: string }) {
  const t = useTranslations("family.idcards");
  const formatDate = useFormatDate();
  const ended = card.state === "REVOKED" || card.state === "REPLACED";
  return (
    <li className="flex gap-3 rounded-2xl border bg-card p-3" data-testid="family-idcard" data-state={card.state}>
      <MediaImage
        mediaId={card.photoMediaId}
        variant="SMALL"
        alt={t("photoAlt", { name: card.displayName })}
        width={72}
        height={90}
        className="h-[90px] w-[72px] shrink-0 rounded-xl object-cover"
        fallback={
          <span aria-hidden className="grid h-[90px] w-[72px] shrink-0 place-items-center rounded-xl bg-muted text-xs text-muted-foreground">
            {t("noPhoto")}
          </span>
        }
      />
      <div className="flex min-w-0 flex-1 flex-col gap-1 text-sm">
        {heading ? <p className="font-semibold">{heading}</p> : null}
        <p className="flex flex-wrap items-center gap-2">
          <Badge variant={card.state === "ACTIVE" ? "default" : card.state === "REVOKED" ? "destructive" : "outline"}>{t(`state.${card.state as "ACTIVE"}`)}</Badge>
          <span className="font-semibold break-words">{card.schoolName}</span>
        </p>
        <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-0.5">
          {card.studentNumber ? (
            <>
              <dt className="text-muted-foreground">{t("studentNumber")}</dt>
              <dd className="font-mono">{card.studentNumber}</dd>
            </>
          ) : null}
          {card.classNames.length > 0 ? (
            <>
              <dt className="text-muted-foreground">{t("classes")}</dt>
              <dd>{card.classNames.join(", ")}</dd>
            </>
          ) : null}
          {card.jobTitle ? (
            <>
              <dt className="text-muted-foreground">{t("jobTitle")}</dt>
              <dd>{card.jobTitle}</dd>
            </>
          ) : null}
          <dt className="text-muted-foreground">{t("cardNo")}</dt>
          <dd className="font-mono">{card.cardNo}</dd>
          {card.validUntil ? (
            <>
              <dt className="text-muted-foreground">{ended ? t("wasValidUntil") : t("validUntil")}</dt>
              <dd>{formatDate(card.validUntil)}</dd>
            </>
          ) : null}
        </dl>
        {ended && isEndReason(card.revokedReason) && card.revokedReason !== "REPLACED" ? <p className="text-muted-foreground">{t(`ended.${card.revokedReason}`)}</p> : null}
      </div>
    </li>
  );
}

/** The ID cards of one child (`GET /me/children/{id}/id-cards`), on the child's page. Nothing is shown while there are none. */
export function ChildIdCards({ studentId, childName, hideSchoolIds = [] }: { studentId: string; childName: string; /** Schools that marked the child transferred: their cards are not shown. */ hideSchoolIds?: readonly string[] }) {
  const t = useTranslations("family.idcards");
  const cards = useQuery({ queryKey: ik.child(studentId), queryFn: () => fetchChildCards(studentId), gcTime: IDCARDS_GC_MS, retry: false });
  if (cards.isPending || cards.isError) return null;
  const shown = cards.data.filter((c) => !hideSchoolIds.includes(c.schoolId));
  if (shown.length === 0) return null;
  return (
    <section className="flex flex-col gap-3" aria-labelledby={`idcards-${studentId}`} data-testid="child-idcards">
      <h2 id={`idcards-${studentId}`} className="flex items-center gap-2 text-lg font-bold">
        <IdCardIcon className="size-5 text-primary" aria-hidden />
        {t("childTitle", { name: childName })}
      </h2>
      <ul className="flex flex-col gap-2">
        {shown.map((card) => (
          <FamilyCard key={card.id} card={card} />
        ))}
      </ul>
      <p className="text-sm text-muted-foreground">{t("noQr")}</p>
    </section>
  );
}

/** "My ID card": the signed-in person's own cards as a student or a staff member (`GET /me/id-cards`). */
export function MyIdCards() {
  const t = useTranslations("family.idcards");
  const cards = useQuery({ queryKey: ik.mine, queryFn: fetchMyCards, gcTime: IDCARDS_GC_MS, retry: false });
  return (
    <div className="mx-auto flex w-full max-w-3xl flex-col gap-4" data-testid="my-idcards">
      <header>
        <h1 className="text-3xl font-bold">{t("myTitle")}</h1>
        <p className="text-muted-foreground">{t("mySubtitle")}</p>
      </header>
      {cards.isPending ? (
        <LoadingRows rows={2} />
      ) : cards.isError ? (
        <ErrorNotice message={errorMessage(cards.error, t("loadFailed"))} onRetry={() => void cards.refetch()} />
      ) : cards.data.length === 0 ? (
        <EmptyNotice icon={IdCardIcon}>{t("myEmpty")}</EmptyNotice>
      ) : (
        <>
          <ul className="flex flex-col gap-2">
            {cards.data.map((card) => (
              <FamilyCard key={card.id} card={card} />
            ))}
          </ul>
          <p className="text-sm text-muted-foreground">{t("noQr")}</p>
        </>
      )}
    </div>
  );
}

/**
 * A school that marked the child TRANSFERRED: the school's name, "Transferred" and the day the child left. The school's
 * features are not offered for it (the caller leaves it out of every list of schools). No destination is ever shown: the API
 * records none (D39).
 */
export function TransferredNotice({ schoolName, leftOn, childName }: { schoolName: string; leftOn?: string; childName: string }) {
  const t = useTranslations("family.idcards.transferred");
  const formatDate = useFormatDate();
  return (
    <Card className="shadow-none" data-testid="transferred-school">
      <CardContent className="flex items-start gap-3">
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-xl bg-muted text-muted-foreground">
          <ArrowRightLeftIcon className="size-5" />
        </span>
        <div className="min-w-0 text-sm">
          <p className="flex flex-wrap items-center gap-2 font-semibold">
            <span className="break-words">{schoolName}</span>
            <Badge variant="secondary">{t("badge")}</Badge>
          </p>
          <p className="text-muted-foreground">{leftOn ? t("bodyOn", { name: childName, date: formatDate(leftOn) }) : t("body", { name: childName })}</p>
        </div>
      </CardContent>
    </Card>
  );
}
