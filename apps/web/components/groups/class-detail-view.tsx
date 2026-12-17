"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, CalendarClockIcon, ChevronRightIcon, EyeOffIcon, GraduationCapIcon, ImageIcon, RepeatIcon, UsersIcon, VideoOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { MediaImage } from "@/components/media/media-image";
import { NothingHere } from "@/components/moderation/nothing-here";
import { MessageTutorButton } from "@/components/tutor-inquiries/contact-tutor";
import { TutorPhoto, VerifiedBadge } from "@/components/tutor-directory/profile-view";
import { ACTION_BAR_PAGE_PADDING, ACTION_PANEL_ID, PanelActionBar } from "@/components/tutoring/panel-action-bar";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { cn } from "@/lib/utils";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { ApiRequestError } from "@/lib/api-error";
import { hasProblemCode } from "@/lib/console/errors";
import { GROUP_COUNTED_READ, fetchGroupClass, gk } from "@/lib/groups/queries";
import { GROUP_LIST_HREF, enrolHref, isFullTime, shownPrice, soonestFirst, splitTimes } from "@/lib/groups/rules";
import type { GroupClass, WeeklyTime } from "@/lib/groups/types";
import { AreaLine, HomeNote, HomePriceLine } from "./home-parts";
import { useAgesText, usePriceLines, useRhythm, ZoneNote } from "./parts";

/**
 * One group class (`/tutoring/group-classes/{classId}`, the id is the only thing in the address). Left: title, the price of a
 * session, the approved image, the words, the tutor with "Message tutor", "About this class" (length and weekly rhythm, who it is
 * for, up to N learners) and what is the same for every time (paid in full when enrolling, host-centred room, not recorded).
 * Right, sticky on wide screens: **Select a weekly time**, one block per time that takes enrolments. Everything shown is what
 * the API sent (the words are plain text; the prices are the soonest time's copied ones); the API decides who may enrol.
 */
export function ClassDetailView({ classId }: { classId: string }) {
  return <TutoringArea>{() => <Detail classId={classId} />}</TutoringArea>;
}

function Detail({ classId }: { classId: string }) {
  const t = useTranslations("groupClasses.detail");
  const problemText = useProblemText();
  const query = useQuery({ queryKey: gk.detail(classId), queryFn: () => fetchGroupClass(classId), ...GROUP_COUNTED_READ });
  if (query.error instanceof ApiRequestError && query.error.status === 404) return <NothingHere />;
  if (query.isError && hasProblemCode(query.error, "tutoring.group_classes_disabled")) return <NothingHere />;
  return (
    <div className="flex flex-col gap-6" data-testid="group-class-detail">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={GROUP_LIST_HREF}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.data ? <ClassBody data={query.data} /> : null}
    </div>
  );
}

export function ClassBody({ data }: { data: GroupClass }) {
  const t = useTranslations("groupClasses.detail");
  const amount = useAmount();
  const ages = useAgesText();
  const times = soonestFirst(data.weeklyTimes);
  const price = shownPrice(times, data.pricePerSessionMinor);
  const currency = times[0]?.currencyCode ?? data.currencyCode;
  // M47d: a class at a place has an area and no price through the platform (an informative amount, or "arranged with the tutor")
  const home = data.deliveryMode === "HOME";
  // The bar below `lg` leads to the weekly times, which sit after every section of the page; only a class with a time has one.
  const showBar = times.length > 0;
  return (
    <div className={cn("grid items-start gap-8 lg:grid-cols-[minmax(0,1fr)_24rem]", showBar && ACTION_BAR_PAGE_PADDING)}>
      <div className="flex min-w-0 flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-3xl leading-tight font-bold break-words" data-testid="class-title">
            {data.title}
          </h1>
          {data.subjectName ? <p className="text-muted-foreground">{data.subjectName}</p> : null}
          {home ? <AreaLine area={data.area} /> : null}
          {home ? <HomePriceLine pricePerSessionMinor={price} currencyCode={currency} className="text-base font-semibold" /> : null}
          {!home && price !== undefined ? (
            <p className="text-xl font-bold" data-testid="class-price">
              {t("pricePerSession", { amount: amount(price, currency) })}
            </p>
          ) : null}
        </header>
        <div className="aspect-video max-w-xl overflow-hidden rounded-3xl bg-muted">
          <MediaImage
            mediaId={data.imageMediaId}
            variant="SMALL"
            alt={t("imageAlt", { title: data.title ?? "" })}
            width={640}
            height={360}
            className="size-full object-cover"
            fallback={
              <span className="grid size-full place-items-center">
                <ImageIcon className="size-12 text-muted-foreground" aria-hidden />
              </span>
            }
          />
        </div>
        {data.description ? (
          <p className="max-w-prose break-words whitespace-pre-wrap" data-testid="class-description">
            {data.description}
          </p>
        ) : null}
        {data.tutor ? <TutorCard tutor={data.tutor} subject={data.subjectName} /> : null}

        <section aria-labelledby="class-about" className="flex flex-col gap-4 border-t pt-6" data-testid="class-about">
          <h2 id="class-about" className="text-2xl font-bold">
            {t("about")}
          </h2>
          <ul className="grid gap-4 sm:grid-cols-3">
            <Fact icon={RepeatIcon} title={t("weekly", { minutes: data.sessionMinutes ?? 0 })} hint={t("weeklyHint")} />
            <Fact icon={GraduationCapIcon} title={ages(data.ageGroups)} hint={t("agesHint")} />
            <Fact icon={UsersIcon} title={t("small")} hint={t("upTo", { count: data.maxLearners ?? 0 })} />
          </ul>
          <p className="text-sm text-muted-foreground" data-testid="class-sessions-info">
            {home ? t("sessionsInfoHome") : t("sessionsInfo")}
          </p>
        </section>

        <section aria-labelledby="class-expect" className="flex flex-col gap-3 border-t pt-6">
          <h2 id="class-expect" className="text-2xl font-bold">
            {t("expect")}
          </h2>
          {home ? (
            <ul className="flex flex-col gap-3" data-testid="class-expect-home">
              <li className="flex items-start gap-3">
                <EyeOffIcon className="mt-0.5 size-5 shrink-0 text-primary" aria-hidden />
                <span>{t("venueAfterAccept")}</span>
              </li>
              <li className="flex items-start gap-3">
                <UsersIcon className="mt-0.5 size-5 shrink-0 text-primary" aria-hidden />
                <span>{t("requestFirst")}</span>
              </li>
            </ul>
          ) : (
            <ul className="flex flex-col gap-3">
              <li className="flex items-start gap-3">
                <EyeOffIcon className="mt-0.5 size-5 shrink-0 text-primary" aria-hidden />
                <span>{t("hostOnly")}</span>
              </li>
              <li className="flex items-start gap-3">
                <VideoOffIcon className="mt-0.5 size-5 shrink-0 text-primary" aria-hidden />
                <span>{t("notRecorded")}</span>
              </li>
            </ul>
          )}
        </section>
      </div>
      <aside id={ACTION_PANEL_ID} tabIndex={-1} aria-label={t("timesTitle")} className="scroll-mt-24 outline-none lg:sticky lg:top-24">
        <TimesPanel data={data} times={times} price={price} currency={currency} />
      </aside>
      {showBar ? <PanelActionBar label={t("timesTitle")} detail={!home && price !== undefined ? t("pricePerSession", { amount: amount(price, currency) }) : null} /> : null}
    </div>
  );
}

function Fact({ icon: Icon, title, hint }: { icon: typeof RepeatIcon; title: string; hint: string }) {
  return (
    <li className="flex flex-col gap-1">
      <Icon className="size-7 text-primary" aria-hidden />
      <p className="text-lg font-bold">{title}</p>
      <p className="text-sm text-muted-foreground">{hint}</p>
    </li>
  );
}

function TutorCard({ tutor, subject }: { tutor: NonNullable<GroupClass["tutor"]>; subject: string | undefined }) {
  const t = useTranslations("groupClasses.detail");
  return (
    <section aria-label={t("tutor")} className="flex flex-wrap items-center gap-4 rounded-3xl border bg-card p-4" data-testid="class-tutor">
      <TutorPhoto mediaId={tutor.photoMediaId} name={tutor.displayName ?? ""} size="card" />
      <div className="flex min-w-0 flex-1 flex-col gap-1.5">
        <p className="text-lg font-bold break-words">{tutor.displayName}</p>
        {tutor.verified ? <VerifiedBadge /> : null}
        {tutor.headline ? <p className="text-sm break-words text-muted-foreground">{tutor.headline}</p> : null}
        {tutor.id ? (
          <Link href={`/tutor-directory/${tutor.id}`} className="inline-flex min-h-11 w-fit items-center text-sm font-medium text-primary underline-offset-4 hover:underline">
            {t("viewTutor")}
          </Link>
        ) : null}
      </div>
      {tutor.id ? <MessageTutorButton tutorId={tutor.id} subjects={subject ? [subject] : []} acceptingLearners={undefined} className="min-h-11" /> : null}
    </section>
  );
}

/** "Select a weekly time": a block per time with the places left, the totals and Enrol; the first few, then "See more times". */
export function TimesPanel({ data, times, price, currency }: { data: GroupClass; times: WeeklyTime[]; price: number | undefined; currency: string | undefined }) {
  const t = useTranslations("groupClasses.detail");
  const amount = useAmount();
  const [all, setAll] = useState(false);
  const { shown, hidden } = splitTimes(times, all);
  const first = times[0];
  const home = data.deliveryMode === "HOME";
  return (
    <div className="flex flex-col gap-4 rounded-3xl border bg-card p-5 shadow-sm" data-testid="times-panel">
      <div className="flex items-baseline justify-between gap-3">
        <h2 className="text-xl font-bold">{t("timesTitle")}</h2>
        {!home && price !== undefined ? <p className="font-bold whitespace-nowrap">{t("pricePerSession", { amount: amount(price, currency) })}</p> : null}
      </div>
      {home ? <HomeNote /> : null}
      <p className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
        <span className="inline-flex items-center gap-1.5">
          <CalendarClockIcon className="size-4" aria-hidden />
          {t("weekly", { minutes: data.sessionMinutes ?? 0 })}
        </span>
        <span className="inline-flex items-center gap-1.5">
          <UsersIcon className="size-4" aria-hidden />
          {t("upTo", { count: data.maxLearners ?? 0 })}
        </span>
      </p>
      {times.length === 0 ? (
        <p role="status" className="rounded-2xl bg-muted p-4 text-sm" data-testid="no-times">
          {t("noTimes")}
        </p>
      ) : (
        <ul className="flex flex-col divide-y">
          {shown.map((time) => (
            <TimeBlock key={time.id} classId={data.id ?? ""} time={time} minutes={data.sessionMinutes} home={home} />
          ))}
        </ul>
      )}
      {first ? <ZoneNote at={first.firstSessionAt} classZone={first.timeZone} /> : null}
      {hidden > 0 ? (
        <Button type="button" variant="outline" className="min-h-12 w-full" onClick={() => setAll(true)} data-testid="more-times">
          {t("moreTimes", { count: hidden })}
        </Button>
      ) : null}
    </div>
  );
}

function TimeBlock({ classId, time, minutes, home }: { classId: string; time: WeeklyTime; minutes: number | undefined; home?: boolean }) {
  const t = useTranslations("groupClasses.detail");
  const rhythm = useRhythm();
  const when = useWhen();
  const prices = usePriceLines();
  const full = isFullTime(time);
  return (
    <li className="flex flex-col gap-2 py-4 first:pt-0" data-testid="time-block" data-full={full || undefined}>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-lg font-bold">{rhythm.weekday(time)}</p>
          <p className="font-medium">{rhythm.clockRange(time, minutes)}</p>
          {time.firstSessionAt ? <p className="text-sm text-muted-foreground">{t("nextClass", { date: when.day(time.firstSessionAt) })}</p> : null}
        </div>
        <div className="flex flex-col items-end gap-2">
          <p className={full ? "text-sm font-semibold text-destructive" : "text-sm font-semibold text-success"} data-testid="places-left">
            {full ? t("full") : t("placesLeft", { count: time.seatsLeft ?? 0 })}
          </p>
          {full || !time.id ? (
            <Button type="button" className="min-h-12 min-w-28" disabled data-testid="enrol-disabled">
              {t("enrol")}
            </Button>
          ) : (
            <Button asChild className="min-h-12 min-w-28" data-testid="enrol">
              <Link href={enrolHref(classId, time.id)}>
                {home ? t("requestPlace") : t("enrol")}
                <ChevronRightIcon className="rtl:rotate-180" aria-hidden />
              </Link>
            </Button>
          )}
        </div>
      </div>
      {home ? (
        <p className="text-sm text-muted-foreground" data-testid="time-sessions">
          {t("sessionsCount", { count: time.sessionCount ?? 0 })}
        </p>
      ) : (
        <p className="text-sm text-muted-foreground" data-testid="time-total">
          {prices.total(time)}
          {time.pricePerSessionMinor !== undefined ? ` · ${prices.perSession(time.pricePerSessionMinor, time.currencyCode)}` : ""}
        </p>
      )}
    </li>
  );
}
