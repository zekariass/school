"use client";

import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { ChevronDownIcon, ChevronRightIcon, ChevronUpIcon, FileSearchIcon, HouseIcon, UsersIcon, XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { StatusChip, useAmount } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { ChipGroup } from "@/components/moderation/chips";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link } from "@/i18n/navigation";
import {
  HOME_STATUSES,
  MARKETPLACE_GC_MS,
  SECTION_STATUSES,
  cancelGroupEnrolment,
  cancelGroupSection,
  fetchGroupSection,
  fetchGroupSections,
  fetchHomeRequests,
  mk,
  type GroupEnrolment,
  type GroupSection,
  type HomeFilters,
  type HomeRequest,
  type PlatformCancelReason,
  type SectionFilters,
  type SectionStatus,
} from "@/lib/console/marketplace";
import { PLATFORM_CANCEL_REASONS } from "@/lib/lessons/types";
import { shortId } from "@/lib/short-id";
import { clockTime, dayName } from "@/lib/tutor-directory/view";
import { knownOr, type Tone } from "@/lib/tutors/view";
import { Fact, CountrySelect, MarketplaceFrame, TutorIdFilter, useRefreshMarketplace } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

/**
 * `/platform/marketplace/classes` (operations, `platform.tutoring.manage`): the weekly times of group classes, with their sessions
 * and enrolments on request (one audited read), and home tutorial requests. Rows carry ids, codes, times, places and money, never a
 * name, an address or what a family wrote: the API sends none of it here. Operations may cancel a weekly time or one enrolment with a
 * reason code (families are refunded the sessions that have not started); the API's refusal is shown in the dialog.
 */
export function MarketplaceClassesView() {
  const t = useTranslations("console.marketplace.classes");
  return (
    <MarketplaceFrame page="classes" title={t("title")} description={t("subtitle")}>
      <Tabs defaultValue="groups">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-full justify-start gap-1 overflow-x-auto sm:w-fit">
          <TabsTrigger value="groups" className="min-h-11 shrink-0 px-4">
            <UsersIcon aria-hidden />
            {t("tabs.groups")}
          </TabsTrigger>
          <TabsTrigger value="home" className="min-h-11 shrink-0 px-4">
            <HouseIcon aria-hidden />
            {t("tabs.home")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="groups" className="mt-4 flex flex-col gap-4">
          <Link href="/platform/tutoring/groups" className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-primary hover:underline" data-testid="all-weekly-times">
            <ChevronRightIcon className="size-4 rtl:rotate-180" aria-hidden />
            {t("allTimes")}
          </Link>
          <GroupSections />
        </TabsContent>
        <TabsContent value="home" className="mt-4 flex flex-col gap-4">
          <HomeRequests />
        </TabsContent>
      </Tabs>
    </MarketplaceFrame>
  );
}

function sectionTone(status: string | undefined): Tone {
  if (status === "RUNNING" || status === "MIN_REACHED" || status === "FULL") return "good";
  if (status === "CANCELLED") return "bad";
  return "neutral";
}

export function GroupSections() {
  const t = useTranslations("console.marketplace");
  const ts = useTranslations("console.marketplace.classes.sectionStatus");
  const [status, setStatus] = useState<string>("");
  const [tutorId, setTutorId] = useState("");
  const filters: SectionFilters = { ...(status ? { status: status as SectionStatus } : {}), ...(tutorId ? { tutorId } : {}) };
  const query = useInfiniteQuery({
    queryKey: mk.sections(filters),
    queryFn: ({ pageParam }) => fetchGroupSections(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: MARKETPLACE_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <div className="flex flex-col gap-4 rounded-2xl border bg-card p-3">
        <ChipGroup<string>
          label={t("filters.status")}
          testId="section-filter-status"
          value={status}
          options={[{ value: "", label: t("filters.any") }, ...SECTION_STATUSES.map((value) => ({ value: value as string, label: ts(value) }))]}
          onChange={setStatus}
        />
        <TutorIdFilter onApply={setTutorId} />
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("classes.groupsEmpty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="group-sections">
        {items.map((section) => (
          <SectionRow key={section.id} section={section} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </>
  );
}

/** One weekly time: when (in its own zone), the places, the money per session and its state; the details open on request. */
export function SectionRow({ section }: { section: GroupSection }) {
  const t = useTranslations("console.marketplace.classes");
  const ts = useTranslations("console.marketplace.classes.sectionStatus");
  const locale = useLocale();
  const amount = useAmount();
  const formatDate = useFormatDate();
  const [open, setOpen] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const status = knownOr<SectionStatus | "">(section.status, SECTION_STATUSES, "");
  const cancellable = section.status !== "CANCELLED" && section.status !== "COMPLETED" && section.status !== "DRAFT";
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="group-section" data-status={section.status}>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="font-semibold">
            {section.dayOfWeek ? t("when", { day: dayName(section.dayOfWeek, locale), time: clockTime(section.startTime), zone: section.timeZone ?? "" }) : null}
          </p>
          <p className="text-sm text-muted-foreground">
            {t("ids", { section: shortId(section.id ?? ""), tutor: shortId(section.tutorId ?? "") })}
            {section.countryCode ? ` · ${section.countryCode}` : ""}
          </p>
        </div>
        <ToneBadge tone={sectionTone(section.status)} testId="section-status">
          {status ? ts(status) : section.status}
        </ToneBadge>
      </div>
      <dl className="grid gap-1 sm:grid-cols-2">
        <Fact label={t("places")}>{t("placesValue", { taken: section.seatsTaken ?? 0, min: section.minLearners ?? 0, max: section.maxLearners ?? 0 })}</Fact>
        <Fact label={t("pricePerSession")}>{amount(section.pricePerSessionMinor, section.currencyCode)}</Fact>
        <Fact label={t("sessions")}>{section.sessionCount ?? 0}</Fact>
        {section.firstSessionOn ? <Fact label={t("firstSession")}>{formatDate(section.firstSessionOn)}</Fact> : null}
      </dl>
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" className="min-h-11" aria-expanded={open} onClick={() => setOpen((v) => !v)} data-testid="section-details">
          {open ? <ChevronUpIcon aria-hidden /> : <ChevronDownIcon aria-hidden />}
          {open ? t("hideDetails") : t("showDetails")}
        </Button>
        {cancellable && section.id ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setCancelling(true)} data-testid="section-cancel">
            <XIcon aria-hidden />
            {t("cancelSection.action")}
          </Button>
        ) : null}
      </div>
      {open && section.id ? <SectionDetail sectionId={section.id} /> : null}
      {cancelling && section.id ? <CancelDialog kind="section" id={section.id} onClose={() => setCancelling(false)} /> : null}
    </li>
  );
}

/** The sessions and enrolments of one weekly time (ids, money, states): read when opened, dropped soon after it closes. */
function SectionDetail({ sectionId }: { sectionId: string }) {
  const t = useTranslations("console.marketplace.classes");
  const tss = useTranslations("console.marketplace.classes.sessionStatus");
  const formatInstant = useFormatInstant();
  const query = useQuery({ queryKey: mk.section(sectionId), queryFn: () => fetchGroupSection(sectionId), gcTime: MARKETPLACE_GC_MS, refetchOnWindowFocus: false, retry: false });
  if (query.isPending) return <LoadingRows rows={2} />;
  if (query.isError) return <ProblemNotice error={query.error} fallback={t("detailFailed")} />;
  const section = query.data;
  const sessions = section.sessions ?? [];
  const enrolments = section.enrolments ?? [];
  return (
    <div className="flex flex-col gap-4 rounded-2xl bg-muted/40 p-3" data-testid="section-detail">
      {section.tutorCancellations !== undefined ? <p className="text-sm">{t("tutorCancellations", { count: section.tutorCancellations })}</p> : null}
      <div className="flex flex-col gap-2">
        <h3 className="font-bold">{t("sessionsHeading")}</h3>
        {sessions.length === 0 ? <p className="text-sm text-muted-foreground">{t("noSessions")}</p> : null}
        <ul className="flex flex-col gap-1">
          {sessions.map((s) => (
            <li key={s.id} className="flex flex-wrap justify-between gap-2 text-sm">
              <span>
                {t("sessionLine", { seq: s.seq ?? 0, when: s.startsAt ? formatInstant(s.startsAt) : "" })}
                {s.learnersAttended !== undefined ? ` · ${t("attended", { count: s.learnersAttended })}` : ""}
              </span>
              <span className="text-muted-foreground">{s.status === "SCHEDULED" || s.status === "COMPLETED" || s.status === "TUTOR_ABSENT" || s.status === "CANCELLED" ? tss(s.status) : s.status}</span>
            </li>
          ))}
        </ul>
      </div>
      <div className="flex flex-col gap-2">
        <h3 className="font-bold">{t("enrolmentsHeading")}</h3>
        {enrolments.length === 0 ? <p className="text-sm text-muted-foreground">{t("noEnrolments")}</p> : null}
        <ul className="flex flex-col gap-2">
          {enrolments.map((e) => (
            <EnrolmentRow key={e.id} enrolment={e} />
          ))}
        </ul>
      </div>
    </div>
  );
}

function EnrolmentRow({ enrolment }: { enrolment: GroupEnrolment }) {
  const t = useTranslations("console.marketplace.classes");
  const amount = useAmount();
  const [cancelling, setCancelling] = useState(false);
  const cancellable = enrolment.status === "CONFIRMED";
  return (
    <li className="flex flex-col gap-2 rounded-xl border bg-card p-3" data-testid="group-enrolment">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-sm">
          {t("enrolmentIds", { enrolment: shortId(enrolment.id ?? ""), learner: shortId(enrolment.learnerId ?? "") })} · {amount(enrolment.amountMinor, enrolment.currencyCode)} ·{" "}
          {t("sessionsPaid", { paid: enrolment.sessionsPaid ?? 0, kept: enrolment.keptSessions ?? 0 })}
        </span>
        <StatusChip status={enrolment.status} />
      </div>
      {(enrolment.refunds ?? []).length > 0 ? (
        <p className="text-sm text-muted-foreground">{t("refunds", { count: (enrolment.refunds ?? []).length })}</p>
      ) : null}
      {cancellable && enrolment.id ? (
        <div>
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setCancelling(true)} data-testid="enrolment-cancel">
            <XIcon aria-hidden />
            {t("cancelEnrolment.action")}
          </Button>
        </div>
      ) : null}
      {cancelling && enrolment.id ? <CancelDialog kind="enrolment" id={enrolment.id} onClose={() => setCancelling(false)} /> : null}
    </li>
  );
}

function CancelDialog({ kind, id, onClose }: { kind: "section" | "enrolment"; id: string; onClose: () => void }) {
  const t = useTranslations("console.marketplace.classes");
  const tc = useTranslations("lessons.reasons.cancel");
  const problemText = useProblemText();
  const refresh = useRefreshMarketplace();
  const cancel = useMutation({
    gcTime: 0,
    mutationFn: (code: PlatformCancelReason) => (kind === "section" ? cancelGroupSection(id, code) : cancelGroupEnrolment(id, code)),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  const key = kind === "section" ? "cancelSection" : "cancelEnrolment";
  return (
    <LessonReasonDialog<PlatformCancelReason>
      title={t(`${key}.title`)}
      description={t(`${key}.body`)}
      confirmLabel={t(`${key}.confirm`)}
      reasonLabel={t("reason")}
      codes={PLATFORM_CANCEL_REASONS}
      codeText={(code) => tc(code)}
      pending={cancel.isPending}
      error={cancel.isError ? problemText(cancel.error, t("actionFailed")) : null}
      onSubmit={(code) => cancel.mutate(code)}
      onClose={onClose}
    />
  );
}

// --- home requests --------------------------------------------------------------------------------------------------

export function HomeRequests() {
  const t = useTranslations("console.marketplace");
  const ts = useTranslations("home.status");
  const [status, setStatus] = useState("");
  const [country, setCountry] = useState("");
  const [tutorId, setTutorId] = useState("");
  const filters: HomeFilters = { ...(status ? { status } : {}), ...(country ? { countryCode: country } : {}), ...(tutorId ? { tutorId } : {}) };
  const query = useInfiniteQuery({
    queryKey: mk.homeRequests(filters),
    queryFn: ({ pageParam }) => fetchHomeRequests(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: MARKETPLACE_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <div className="flex flex-col gap-4 rounded-2xl border bg-card p-3">
        <ChipGroup<string>
          label={t("filters.status")}
          testId="home-filter-status"
          value={status}
          options={[{ value: "", label: t("filters.any") }, ...HOME_STATUSES.map((value) => ({ value: value as string, label: ts(value) }))]}
          onChange={setStatus}
        />
        <div className="flex flex-wrap items-start gap-4">
          <CountrySelect value={country} onChange={setCountry} label={t("filters.country")} anyLabel={t("filters.anyCountry")} />
          <div className="min-w-72 flex-1">
            <TutorIdFilter onApply={setTutorId} />
          </div>
        </div>
      </div>
      <p className="text-sm text-muted-foreground">{t("classes.homeNote")}</p>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={HouseIcon}>{t("classes.homeEmpty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="home-requests">
        {items.map((request) => (
          <HomeRequestRow key={request.id} request={request} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </>
  );
}

const HOME_REASONS = ["NOT_AVAILABLE", "OUTSIDE_AREA", "SUBJECT_NOT_OFFERED", "TIMES_DONT_FIT", "CHANGED_MIND", "FOUND_ANOTHER_TUTOR", "UNAVAILABLE", "OTHER", "EXPIRED"] as const;

/** One home request: ids, codes and times only (never an address, the requirements, a name or the lesson times). */
export function HomeRequestRow({ request }: { request: HomeRequest }) {
  const t = useTranslations("console.marketplace.classes");
  const ts = useTranslations("home.status");
  const tr = useTranslations("home.reasons");
  const formatInstant = useFormatInstant();
  const status = knownOr<(typeof HOME_STATUSES)[number] | "">(request.status, HOME_STATUSES, "");
  const reason = knownOr<(typeof HOME_REASONS)[number] | "">(request.reasonCode, HOME_REASONS, "");
  return (
    <li className="flex flex-col gap-2 rounded-2xl border bg-card p-3" data-testid="home-request" data-status={request.status}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <p className="text-sm">
          {t("homeIds", { request: shortId(request.id ?? ""), tutor: shortId(request.tutorId ?? ""), family: shortId(request.requestedBy ?? "") })}
          {request.countryCode ? ` · ${request.countryCode}` : ""}
        </p>
        <ToneBadge tone={request.status === "ACCEPTED" || request.status === "COMPLETED" ? "good" : request.status === "CANCELLED" || request.status === "DECLINED" ? "bad" : "neutral"}>
          {status ? ts(status) : request.status}
        </ToneBadge>
      </div>
      <dl className="grid gap-1 sm:grid-cols-2">
        {request.createdAt ? <Fact label={t("created")}>{formatInstant(request.createdAt)}</Fact> : null}
        {request.expiresAt ? <Fact label={t("expires")}>{formatInstant(request.expiresAt)}</Fact> : null}
        {request.acceptedAt ? <Fact label={t("accepted")}>{formatInstant(request.acceptedAt)}</Fact> : null}
        {request.closedAt ? <Fact label={t("closed")}>{`${formatInstant(request.closedAt)}${request.closedBy ? ` · ${request.closedBy}` : ""}`}</Fact> : null}
        {request.reasonCode ? <Fact label={t("reason")}>{reason ? tr(reason) : request.reasonCode}</Fact> : null}
      </dl>
    </li>
  );
}
