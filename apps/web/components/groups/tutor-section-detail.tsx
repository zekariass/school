"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CalendarClockIcon, CheckIcon, FlagIcon, MinusIcon, PencilIcon, SendIcon, UsersIcon, VideoIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { DocumentLink } from "@/components/document-link";
import { useAmount, useNow, useWhen } from "@/components/lessons/hooks";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { GROUPS_GC_MS, fetchMyClass, fetchMySection, gk, publishSection } from "@/lib/groups/queries";
import { TUTOR_GROUPS_HREF, attended, groupClassroomLink, knownAgeBand, rosterCounts, sectionActions, sessionJoinState } from "@/lib/groups/rules";
import type { EnrolmentStatus, RosterEntry, SectionMine, SessionMine } from "@/lib/groups/types";
import type { Tone } from "@/lib/tutors/view";
import { HomeNote, HomePriceLine } from "./home-parts";
import { SectionChip, SessionChip, useRhythm, ZoneNote } from "./parts";
import { TutorPlaces } from "./tutor-places";
import { VenueCard } from "./venue-form";
import { CancelSectionDialog, MoveDeadlineDialog, SectionFormDialog } from "./section-dialogs";

type Dialog = "edit" | "deadline" | "cancel" | null;

/**
 * One weekly time of a class for its tutor (`/tutor/group-sections/{sectionId}`, where the notifications lead): the rhythm, the
 * money, the places and the deadline (movable once), the sessions with Start (a **host** seat) and how many learners attended,
 * and the roster. **A roster entry is a first name, an age band and a grade, and the state of the place as a status**: no family,
 * no contact, no payment detail, no surname. Publish, edit (a draft), move the deadline and cancel follow what the API says
 * (`canCancel`, `deadlineMovable`, the status); it decides every action again and its refusals are shown in its words.
 */
export function TutorSectionDetail({ sectionId, now: nowOverride }: { sectionId: string; now?: number }) {
  const t = useTranslations("groupClasses.tutor.section");
  const problemText = useProblemText();
  const now = useNow(30_000, true, nowOverride);
  const section = useQuery({ queryKey: gk.mySection(sectionId), queryFn: () => fetchMySection(sectionId), gcTime: GROUPS_GC_MS, refetchOnWindowFocus: false, retry: false });
  const classId = section.data?.classId;
  const cls = useQuery({ queryKey: gk.myClass(classId ?? ""), queryFn: () => fetchMyClass(classId ?? ""), enabled: !!classId, gcTime: GROUPS_GC_MS, refetchOnWindowFocus: false, retry: false });
  if (section.error instanceof ApiRequestError && section.error.status === 404) return <NothingHere />;
  return (
    <div className="flex flex-col gap-6" data-testid="tutor-section">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={TUTOR_GROUPS_HREF}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {section.isPending ? <LoadingRows rows={3} /> : null}
      {section.isError ? <ErrorNotice message={problemText(section.error, t("loadFailed"))} onRetry={() => void section.refetch()} /> : null}
      {section.data ? <SectionBody section={section.data} title={cls.data?.title} minutes={cls.data?.sessionMinutes} now={now} /> : null}
    </div>
  );
}

export function SectionBody({ section, title, minutes, now }: { section: SectionMine; title: string | undefined; minutes: number | undefined; now: number }) {
  const t = useTranslations("groupClasses.tutor.section");
  const when = useWhen();
  const amount = useAmount();
  const rhythm = useRhythm();
  const [dialog, setDialog] = useState<Dialog>(null);
  const actions = sectionActions(section);
  const counts = rosterCounts(section.roster);
  const sessions = [...(section.sessions ?? [])].sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0));
  const first = sessions[0]?.startsAt;
  // M47d: a HOME time has no money, no classroom and no payments: places (requests and seats) and a sealed venue instead
  const home = section.deliveryMode === "HOME";
  const venueOpen = section.status !== "COMPLETED" && section.status !== "CANCELLED";

  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h1 className="text-2xl font-bold break-words">{title ?? t("title")}</h1>
        <SectionChip status={section.status} />
      </div>

      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[11rem_1fr]" data-testid="section-summary">
        {first ? (
          <>
            <dt className="text-muted-foreground">{t("weekly")}</dt>
            <dd>
              <p className="font-semibold">{rhythm.line({ firstSessionAt: first }, minutes)}</p>
              <ZoneNote at={first} classZone={section.timeZone} />
            </dd>
          </>
        ) : (
          <>
            <dt className="text-muted-foreground">{t("weekly")}</dt>
            <dd className="font-semibold">
              {section.firstSessionOn} {(section.startTime ?? "").slice(0, 5)}
              {section.timeZone ? ` (${section.timeZone})` : ""}
            </dd>
          </>
        )}
        <dt className="text-muted-foreground">{t("sessionsCount")}</dt>
        <dd>{section.sessionCount}</dd>
        <dt className="text-muted-foreground">{t("price")}</dt>
        <dd className="font-semibold tabular-nums">
          {home ? (
            <HomePriceLine pricePerSessionMinor={section.pricePerSessionMinor} currencyCode={section.currencyCode} />
          ) : (
            <>
              {amount(section.pricePerSessionMinor, section.currencyCode)} · {amount(section.totalMinor, section.currencyCode)}
            </>
          )}
        </dd>
        <dt className="text-muted-foreground">{t("places")}</dt>
        <dd data-testid="section-places">
          {home
            ? t("placesLineHome", { accepted: section.confirmed ?? 0, max: section.maxLearners ?? 0, min: section.minLearners ?? 0 })
            : t("placesLine", { taken: section.seatsTaken ?? 0, max: section.maxLearners ?? 0, paid: section.confirmed ?? counts.paid, min: section.minLearners ?? 0 })}
        </dd>
        {section.enrolmentDeadline ? (
          <>
            <dt className="text-muted-foreground">{t("deadline")}</dt>
            <dd data-testid="section-deadline">
              {when.day(section.enrolmentDeadline)}, {when.clock(section.enrolmentDeadline)}
              {section.deadlineMovable ? <span className="block text-muted-foreground">{t("deadlineMovable")}</span> : null}
            </dd>
          </>
        ) : null}
      </dl>

      {section.status === "OPEN" || section.status === "MIN_REACHED" ? (
        <p role="status" className="rounded-2xl bg-muted p-4 text-sm" data-testid="section-below-min-note">
          {t("minNote", { min: section.minLearners ?? 0 })}
        </p>
      ) : null}

      {home ? <HomeNote /> : null}

      <div className="flex flex-wrap gap-2" data-testid="section-actions">
        {actions.publish ? <PublishButton sectionId={section.id ?? ""} needsVenue={home && !section.venueGiven} /> : null}
        {actions.edit ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("edit")} data-testid="edit-section">
            <PencilIcon aria-hidden />
            {t("edit")}
          </Button>
        ) : null}
        {actions.moveDeadline ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("deadline")} data-testid="move-deadline">
            <CalendarClockIcon aria-hidden />
            {t("moveDeadline")}
          </Button>
        ) : null}
        {actions.cancel ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("cancel")} data-testid="cancel-section">
            <XCircleIcon aria-hidden />
            {t("cancel")}
          </Button>
        ) : null}
      </div>

      {section.status === "CANCELLED" ? <CancelledNote section={section} /> : null}

      {home && venueOpen ? <VenueCard sectionId={section.id ?? ""} given={section.venueGiven === true} editable /> : null}
      <SessionsList sessions={sessions} now={now} home={home} />
      {home ? <TutorPlaces places={section.places ?? []} maxLearners={section.maxLearners} /> : <Roster roster={section.roster ?? []} sessions={sessions} />}

      {dialog === "edit" ? <SectionFormDialog classId={section.classId ?? ""} mine={section} onClose={() => setDialog(null)} /> : null}
      {dialog === "deadline" ? <MoveDeadlineDialog section={section} onClose={() => setDialog(null)} /> : null}
      {dialog === "cancel" ? <CancelSectionDialog sectionId={section.id ?? ""} onClose={() => setDialog(null)} /> : null}
    </>
  );
}

function PublishButton({ sectionId, needsVenue }: { sectionId: string; needsVenue: boolean }) {
  const t = useTranslations("groupClasses.tutor.section");
  const problemText = useProblemText();
  const client = useQueryClient();
  const publish = useMutation({
    gcTime: 0,
    mutationFn: () => publishSection(sectionId),
    onSuccess: () => client.invalidateQueries({ queryKey: gk.root }),
  });
  return (
    <div className="flex flex-col gap-1">
      <Button type="button" className="min-h-11" disabled={publish.isPending || needsVenue} onClick={() => publish.mutate()} data-testid="publish-section">
        <SendIcon aria-hidden />
        {t("publish")}
      </Button>
      {needsVenue ? (
        <p role="status" className="text-sm text-muted-foreground" data-testid="publish-needs-venue">
          {t("needsVenue")}
        </p>
      ) : null}
      {publish.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive" data-testid="publish-problem">
          {problemText(publish.error, t("publishFailed"))}
        </p>
      ) : null}
    </div>
  );
}

function CancelledNote({ section }: { section: SectionMine }) {
  const t = useTranslations("groupClasses.tutor.section");
  const tr = useTranslations("lessons.reasons.cancel");
  const tb = useTranslations("lessons.cancelledBy");
  const c = section.cancellation;
  const known = (["FAMILY", "TUTOR", "PLATFORM"] as const).find((role) => role === c?.byRole);
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" data-testid="section-cancelled">
      <h2 className="text-lg font-semibold">{t("cancelledTitle")}</h2>
      <p>{known ? tb(known) : t("cancelledGeneric")}</p>
      {c?.reasonCode ? <p className="text-muted-foreground">{c.reasonCode === "MIN_NOT_REACHED" ? t("minNotReached") : tr(knownCancel(c.reasonCode))}</p> : null}
      <p className="text-muted-foreground">{section.deliveryMode === "HOME" ? t("cancelledHomeNote") : t("refundedNote")}</p>
    </section>
  );
}

const CANCEL_KEYS = ["SCHEDULE_CHANGE", "NO_LONGER_NEEDED", "LEARNER_UNWELL", "TUTOR_UNAVAILABLE", "TECHNICAL_PROBLEM", "OTHER", "SAFETY", "TUTOR_SUSPENDED", "PLATFORM_ERROR", "LEARNER_LINK_ENDED", "ACCOUNT_ERASED"] as const;
const knownCancel = (code: string): (typeof CANCEL_KEYS)[number] => ((CANCEL_KEYS as readonly string[]).includes(code) ? (code as (typeof CANCEL_KEYS)[number]) : "OTHER");

/** Every session with its state, how many learner seats attended, and Start (the host's seat) while it is open. */
function SessionsList({ sessions, now, home }: { sessions: SessionMine[]; now: number; home?: boolean }) {
  const t = useTranslations("groupClasses.tutor.section");
  const when = useWhen();
  if (sessions.length === 0) return null;
  return (
    <section aria-labelledby="tutor-sessions" className="flex flex-col gap-3">
      <h2 id="tutor-sessions" className="text-lg font-semibold">
        {t("sessions")}
      </h2>
      <ol className="flex flex-col gap-2" data-testid="tutor-sessions">
        {sessions.map((session) => {
          const state = sessionJoinState({ status: session.status, paid: true, canJoin: session.canJoin, joinOpensAt: session.joinOpensAt, endsAt: session.endsAt }, now);
          return (
            <li key={session.id} className="flex flex-col gap-2 rounded-2xl border bg-card p-4" data-testid="tutor-session" data-status={session.status}>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="min-w-0">
                  <p className="font-semibold">{t("sessionNumber", { number: session.seq ?? 0 })}</p>
                  <p className="text-sm text-muted-foreground">{when.range(session.startsAt, session.endsAt)}</p>
                  {home ? null : (
                    <p className="text-sm text-muted-foreground" data-testid="session-attended">
                      {t("attended", { count: session.learnersAttended ?? 0 })}
                    </p>
                  )}
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  {(session.openDisputes ?? 0) > 0 ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-destructive/10 px-2 py-0.5 text-xs font-semibold text-destructive" data-testid="session-disputed">
                      <FlagIcon className="size-3.5" aria-hidden />
                      {t("disputed")}
                    </span>
                  ) : null}
                  <SessionChip status={session.status} />
                </div>
              </div>
              {(session.openDisputes ?? 0) > 0 ? <p className="text-sm text-muted-foreground" data-testid="session-disputed-note">{t("disputedNote")}</p> : null}
              {!home && state !== "closed" ? (
                state === "open" ? (
                  <Button asChild className="min-h-12 self-start" data-testid="host-join">
                    <DocumentLink href={groupClassroomLink(session.id ?? "", "tutor")}>
                      <VideoIcon aria-hidden />
                      {t("start")}
                    </DocumentLink>
                  </Button>
                ) : (
                  <div className="flex flex-col gap-1">
                    <Button type="button" className="min-h-12 self-start" disabled data-testid="host-join-later">
                      <VideoIcon aria-hidden />
                      {t("start")}
                    </Button>
                    {session.joinOpensAt ? <p className="text-sm text-muted-foreground">{t("opensAt", { when: `${when.clock(session.joinOpensAt)} (${when.day(session.joinOpensAt)})` })}</p> : null}
                  </div>
                )
              ) : null}
            </li>
          );
        })}
      </ol>
    </section>
  );
}

const STATUS_TONES: Record<EnrolmentStatus, Tone> = { CONFIRMED: "good", COMPLETED: "good", HELD: "neutral", EXPIRED: "neutral", CANCELLED: "bad", REFUNDED: "bad" };

/**
 * The roster: one row per learner, **first name, age band, grade** and the place's state ("paid", "held, payment pending", ...) as
 * a status, with a mark per session the learner's seat attended. Nothing else of the learner or of the family is shown.
 */
function Roster({ roster, sessions }: { roster: readonly RosterEntry[]; sessions: SessionMine[] }) {
  const t = useTranslations("groupClasses.tutor.section");
  const ts = useTranslations("groupClasses.rosterStatus");
  const tb = useTranslations("lessons.ageBand");
  return (
    <section aria-labelledby="tutor-roster" className="flex flex-col gap-3">
      <h2 id="tutor-roster" className="flex items-center gap-2 text-lg font-semibold">
        <UsersIcon className="size-5 text-primary" aria-hidden />
        {t("roster")}
      </h2>
      {roster.length === 0 ? (
        <p role="status" className="rounded-2xl bg-muted p-4 text-sm" data-testid="roster-empty">
          {t("rosterEmpty")}
        </p>
      ) : (
        <div className="relative overflow-x-auto rounded-2xl border bg-card">
          <table className="w-full text-start text-sm" data-testid="roster">
            <caption className="sr-only">{t("roster")}</caption>
            <thead>
              <tr className="border-b text-start">
                <th scope="col" className="p-3 text-start font-semibold">
                  {t("learner")}
                </th>
                <th scope="col" className="p-3 text-start font-semibold">
                  {t("band")}
                </th>
                <th scope="col" className="p-3 text-start font-semibold">
                  {t("grade")}
                </th>
                <th scope="col" className="p-3 text-start font-semibold">
                  {t("place")}
                </th>
                {sessions.map((session) => (
                  <th key={session.id} scope="col" className="p-3 text-center font-semibold">
                    <span className="sr-only">{t("sessionNumber", { number: session.seq ?? 0 })}</span>
                    <span aria-hidden>{session.seq}</span>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {roster.map((entry) => {
                const status = (entry.status ?? "HELD") as EnrolmentStatus;
                return (
                  <tr key={entry.enrolmentId} className="border-b last:border-0" data-testid="roster-row">
                    <th scope="row" className="p-3 text-start font-semibold break-words">
                      {entry.firstName}
                    </th>
                    <td className="p-3">{tb(knownAgeBand(entry.ageBand))}</td>
                    <td className="p-3">{entry.gradeLabel ?? ""}</td>
                    <td className="p-3">
                      <ToneBadge tone={STATUS_TONES[status] ?? "neutral"}>{ts(status)}</ToneBadge>
                    </td>
                    {sessions.map((session) => (
                      <td key={session.id} className="p-3 text-center">
                        {attended(entry, session.seq) ? (
                          <>
                            <CheckIcon className="mx-auto size-4 text-success" aria-hidden />
                            <span className="sr-only">{t("didAttend")}</span>
                          </>
                        ) : (
                          <>
                            <MinusIcon className="mx-auto size-4 text-muted-foreground" aria-hidden />
                            <span className="sr-only">{t("didNotAttend")}</span>
                          </>
                        )}
                      </td>
                    ))}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
