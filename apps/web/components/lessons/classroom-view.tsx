"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { FlagIcon, LogOutIcon, VideoIcon, VideoOffIcon } from "lucide-react";
import dynamic from "next/dynamic";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useState } from "react";
import { LoadingRows } from "@/components/console/states";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { PageHeader } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { LESSONS_GC_MS, fetchBooking, joinLesson, lk } from "@/lib/lessons/queries";
import { isSimulatedProvider, joinProblemOf } from "@/lib/lessons/rules";
import type { JoinTicket } from "@/lib/lessons/types";
import { SimulatedRoom } from "./simulated-room";

// The kit defines custom elements when it is imported: it is loaded here only, in the browser only, and only when a seat exists.
const RealtimeRoom = dynamic(() => import("./realtime-room"), {
  ssr: false,
  loading: () => <LoadingRows rows={2} />,
});

/**
 * The classroom of one lesson (`/tutoring/classroom/{bookingId}`). The page first explains (the lesson is not recorded; the
 * camera and microphone are asked for inside the room, when the person chooses them), and "Join" then asks the API for the seat
 * (`POST /tutoring/bookings/{id}/join`, `observe` for "Watch the lesson"). The answer's token lives in this component's state
 * only: never in an address, storage, the query cache (the call is a mutation that is dropped at once) or a log, and it is
 * dropped when the person leaves. With the `SIMULATED` provider a placeholder room says it is simulated.
 */
export function ClassroomView({ bookingId, watch }: { bookingId: string; watch: boolean }) {
  const t = useTranslations("lessons.classroom");
  const problemText = useProblemText();
  const [ticket, setTicket] = useState<JoinTicket | null>(null);
  const join = useMutation({
    gcTime: 0,
    mutationFn: () => joinLesson(bookingId, watch),
    onSuccess: (answer) => setTicket(answer),
  });
  // The answer is copied into state above; the mutation's own copy of it is dropped at once.
  const { isSuccess, reset } = join;
  useEffect(() => {
    if (isSuccess) reset();
  }, [isSuccess, reset]);
  const leave = useCallback(() => setTicket(null), []);
  const kind = join.isError ? joinProblemOf(join.error) : null;

  return (
    <div className="flex w-full flex-col gap-6" data-testid="classroom">
      <PageHeader icon={VideoIcon} title={t("title")} description={watch ? t("watchLead") : t("lead")} />
      <p className="flex items-start gap-2 rounded-2xl bg-muted p-4 text-sm" data-testid="not-recorded">
        <VideoOffIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
        {t("notRecorded")}
      </p>
      {ticket ? (
        <Stage ticket={ticket} bookingId={bookingId} onLeave={leave} />
      ) : (
        <div className="flex flex-col gap-4 rounded-3xl border bg-card p-6" data-testid="classroom-before">
          <p className="text-muted-foreground">{t("before")}</p>
          {join.isError ? (
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid={`join-problem-${kind}`}>
              {problemText(join.error, t("joinFailed"))}
            </p>
          ) : null}
          <div className="flex flex-wrap gap-2">
            <Button type="button" className="min-h-12" disabled={join.isPending} onClick={() => join.mutate()} data-testid="classroom-join">
              <VideoIcon aria-hidden />
              {join.isPending ? t("joining") : watch ? t("watch") : t("join")}
            </Button>
            <Button asChild variant="outline" className="min-h-12">
              <Link href="/tutoring/lessons">{t("back")}</Link>
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}

/** The room (the provider's, or the placeholder) with Leave and Report; `onLeave` drops the token from memory. */
export function Stage({ ticket, bookingId, onLeave }: { ticket: JoinTicket; bookingId: string; onLeave: () => void }) {
  const t = useTranslations("lessons.classroom");
  const router = useRouter();
  const [reporting, setReporting] = useState(false);
  const host = ticket.role === "HOST";
  // A family seat can report the tutor (the booking names the tutor's id); the tutor's seat has nothing to report here.
  const booking = useQuery({ queryKey: lk.booking(bookingId), queryFn: () => fetchBooking(bookingId), enabled: !host, gcTime: LESSONS_GC_MS, staleTime: 60_000, refetchOnWindowFocus: false, retry: false });
  const tutorId = booking.data?.tutor?.id;
  const finish = useCallback(() => {
    onLeave();
    router.push(host ? "/tutor" : "/tutoring/lessons");
  }, [onLeave, router, host]);

  return (
    <div className="flex flex-col gap-4" data-testid="classroom-stage">
      {isSimulatedProvider(ticket.provider) || !ticket.token ? (
        <SimulatedRoom role={ticket.role} expiresAt={ticket.expiresAt} />
      ) : (
        <RealtimeRoom authToken={ticket.token} onLeft={finish} label={t("roomLabel")} />
      )}
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" className="min-h-11" onClick={finish} data-testid="classroom-leave">
          <LogOutIcon aria-hidden />
          {t("leave")}
        </Button>
        {!host && tutorId ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setReporting(true)} data-testid="classroom-report">
            <FlagIcon aria-hidden />
            {t("report")}
          </Button>
        ) : null}
      </div>
      {reporting && tutorId ? <ReportDialog target={{ type: "TUTOR_PROFILE", id: tutorId }} platform onClose={() => setReporting(false)} /> : null}
    </div>
  );
}
