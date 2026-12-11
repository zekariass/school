"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { FlagIcon, LogOutIcon, VideoIcon, VideoOffIcon } from "lucide-react";
import dynamic from "next/dynamic";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useRef, useState } from "react";
import { LoadingRows } from "@/components/console/states";
import { DocumentLink, useLoadDocument } from "@/components/document-link";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { PageHeader } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { LESSONS_GC_MS, fetchBooking, joinLesson, lk } from "@/lib/lessons/queries";
import { backAfterClassroom, isSimulatedProvider, joinProblemOf } from "@/lib/lessons/rules";
import type { JoinTicket } from "@/lib/lessons/types";
import { SimulatedRoom } from "./simulated-room";

// The kit defines custom elements when it is imported: it is loaded here only, in the browser only, and only when a seat exists.
const RealtimeRoom = dynamic(() => import("./realtime-room"), {
  ssr: false,
  loading: () => <LoadingRows rows={2} />,
});

/**
 * The classroom of one lesson (`/tutoring/classroom/{bookingId}`). The page first explains (the lesson is not recorded; the
 * camera and microphone are asked for inside the room), and "Join" then asks the API for the seat
 * (`POST /tutoring/bookings/{id}/join`, `observe` for "Watch the lesson"). The answer's token lives in this component's state
 * only: never in an address, storage, the query cache (the call is a mutation that is dropped at once) or a log, and it is
 * dropped when the person leaves. With the `SIMULATED` provider a placeholder room says it is simulated.
 *
 * The page is entered and left with **full document loads** (`DocumentLink`, `useLoadDocument`): its CSP and Permissions-Policy
 * are headers of this document and a client-side navigation would keep the headers of the page before it. `host` ("the tutor
 * came from the tutor's lessons") only decides where Back and Leave go; the API decides who may join.
 */
export function ClassroomView({ bookingId, watch, host = false }: { bookingId: string; watch: boolean; host?: boolean }) {
  const t = useTranslations("lessons.classroom");
  const problemText = useProblemText();
  const [ticket, setTicket] = useState<JoinTicket | null>(null);
  const [roomFailed, setRoomFailed] = useState(false);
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
  const failed = useCallback(() => {
    setTicket(null);
    setRoomFailed(true);
  }, []);
  const kind = join.isError ? joinProblemOf(join.error) : null;

  return (
    <div className="flex w-full flex-col gap-6" data-testid="classroom">
      <PageHeader icon={VideoIcon} title={t("title")} description={watch ? t("watchLead") : t("lead")} />
      <p className="flex items-start gap-2 rounded-2xl bg-muted p-4 text-sm" data-testid="not-recorded">
        <VideoOffIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
        {t("notRecorded")}
      </p>
      {ticket ? (
        <Stage ticket={ticket} bookingId={bookingId} host={host} onLeave={leave} onFailed={failed} />
      ) : (
        <div className="flex flex-col gap-4 rounded-3xl border bg-card p-6" data-testid="classroom-before">
          <p className="text-muted-foreground">{t("before")}</p>
          {join.isError ? (
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid={`join-problem-${kind}`}>
              {problemText(join.error, t("joinFailed"))}
            </p>
          ) : roomFailed ? (
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="room-failed">
              {t("joinFailed")}
            </p>
          ) : null}
          <div className="flex flex-wrap gap-2">
            <Button
              type="button"
              className="min-h-12"
              disabled={join.isPending}
              onClick={() => {
                setRoomFailed(false);
                join.mutate();
              }}
              data-testid="classroom-join"
            >
              <VideoIcon aria-hidden />
              {join.isPending ? t("joining") : watch ? t("watch") : t("join")}
            </Button>
            <Button asChild variant="outline" className="min-h-12">
              <DocumentLink href={backAfterClassroom(host)} data-testid="classroom-back">
                {host ? t("backTutor") : t("back")}
              </DocumentLink>
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}

/**
 * The room (the provider's, or the placeholder) with Leave and Report. Leave ends the meeting (the room registered its leave
 * function), drops the token from memory and goes back with a full document load, so the next page has its own policy.
 */
export function Stage({ ticket, bookingId, host, onLeave, onFailed }: { ticket: JoinTicket; bookingId: string; host?: boolean; onLeave: () => void; onFailed?: () => void }) {
  const t = useTranslations("lessons.classroom");
  const load = useLoadDocument();
  const [reporting, setReporting] = useState(false);
  const leaveRoom = useRef<(() => void) | null>(null);
  const register = useCallback((leave: (() => void) | null) => {
    leaveRoom.current = leave;
  }, []);
  const seatIsHost = host === true || ticket.role === "HOST";
  // A family seat can report the lesson (target TUTORING_LESSON, the booking's id, once the booking is known); the tutor's seat reports from its lessons list.
  const booking = useQuery({ queryKey: lk.booking(bookingId), queryFn: () => fetchBooking(bookingId), enabled: !seatIsHost, gcTime: LESSONS_GC_MS, staleTime: 60_000, refetchOnWindowFocus: false, retry: false });
  const hasBooking = Boolean(booking.data?.id);
  const finish = useCallback(() => {
    leaveRoom.current?.();
    onLeave();
    load(backAfterClassroom(seatIsHost));
  }, [onLeave, load, seatIsHost]);

  return (
    <div className="flex flex-col gap-4" data-testid="classroom-stage">
      {isSimulatedProvider(ticket.provider) || !ticket.token ? (
        <SimulatedRoom role={ticket.role} expiresAt={ticket.expiresAt} />
      ) : (
        <RealtimeRoom authToken={ticket.token} onLeft={finish} onFailed={onFailed ?? onLeave} registerLeave={register} label={t("roomLabel")} connecting={t("connecting")} />
      )}
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" className="min-h-11" onClick={finish} data-testid="classroom-leave">
          <LogOutIcon aria-hidden />
          {t("leave")}
        </Button>
        {!seatIsHost && hasBooking ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setReporting(true)} data-testid="classroom-report">
            <FlagIcon aria-hidden />
            {t("report")}
          </Button>
        ) : null}
      </div>
      {reporting && hasBooking ? <ReportDialog target={{ type: "TUTORING_LESSON", id: bookingId }} platform onClose={() => setReporting(false)} /> : null}
    </div>
  );
}
