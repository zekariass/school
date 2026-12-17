"use client";

import { RealtimeKitProvider, useRealtimeKitClient } from "@cloudflare/realtimekit-react";
import { RtkMeeting, createDefaultConfig } from "@cloudflare/realtimekit-react-ui";
import { useEffect, useMemo, useRef } from "react";
import { CLASSROOM_OVERRIDES, bindLeave, clearKitStorage, hostOnlyMeeting, removeGoogleFontLinks, restrictClassroomConfig, restrictGroupSeatConfig, silenceOthers, type StorageLike, type SilenceableMeeting } from "@/lib/lessons/classroom-config";

/** The browser's `localStorage` for removing the kit's keys only, or null when it is blocked. */
function kitStorage(): StorageLike | null {
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

/**
 * The provider's classroom (RealtimeKit's UI kit) inside our frame. It is loaded only on the classroom page and only in the
 * browser (`next/dynamic`, `ssr: false`: the kit defines custom elements on import). `authToken` is the seat's token from the
 * join answer: it is handed to the SDK once and kept nowhere else (no storage, address, query cache or log of ours).
 *
 * Rules (`lib/lessons/classroom-config.ts`): nothing is switched on before the person chooses it in the kit's setup screen, no
 * recording is ever started, the kit gets a UI config **without** any chat, file, poll, plugin or broadcast element and without
 * a Google font (`loadConfigFromPreset` is off, and any font link the kit still adds is removed), the kit's browser storage is
 * cleared when the seat ends, and the meeting is **left** on the Leave button (`registerLeave`), when the component goes and when
 * the page is hidden or closed. `onLeft` runs when the person leaves from the kit's own button; `onFailed` when the room could
 * not be opened (the SDK's error text is never read or logged).
 *
 * `hostOnly` is a **learner's or observer's seat in a group room** (D64: host-centred): the kit's config also loses every element
 * that shows who else is in the room (`restrictGroupSeatConfig`: counts, name tags, "joined" notices, captions) and the meeting it
 * is given lists only the host (`hostOnlyMeeting`, the participant whose `customParticipantId` is the join answer's `hostRef`;
 * nobody when there is none), so the grid draws the host's tile and nobody else's, and every other participant's audio, video and
 * screen is switched off locally (`silenceOthers`). The provider's presets are the first lock; this is the second and third.
 */
export default function RealtimeRoom({
  authToken,
  onLeft,
  onFailed,
  registerLeave,
  label,
  connecting,
  hostOnly = false,
  hostRef,
}: {
  authToken: string;
  onLeft: () => void;
  onFailed: () => void;
  registerLeave: (leave: (() => void) | null) => void;
  label: string;
  connecting: string;
  hostOnly?: boolean;
  hostRef?: string | undefined;
}) {
  const [meeting, initMeeting] = useRealtimeKitClient();
  const config = useMemo(() => (hostOnly ? restrictGroupSeatConfig(createDefaultConfig()) : restrictClassroomConfig(createDefaultConfig())), [hostOnly]);
  const kitMeeting = useMemo(() => (meeting && hostOnly ? hostOnlyMeeting(meeting as never, hostRef) : meeting), [meeting, hostOnly, hostRef]);
  // The latest callbacks, so that a new function from the parent never re-runs the effects (which would leave the meeting).
  const failed = useRef(onFailed);
  const leftRef = useRef(onLeft);
  useEffect(() => {
    failed.current = onFailed;
    leftRef.current = onLeft;
  });

  // The kit adds a Google font link when its config asks for one; whatever appears is removed at once.
  useEffect(() => {
    removeGoogleFontLinks(document);
    const observer = new MutationObserver(() => removeGoogleFontLinks(document));
    observer.observe(document.head, { childList: true });
    void initMeeting({ authToken, defaults: { audio: false, video: false } }).catch(() => failed.current());
    return () => {
      observer.disconnect();
      clearKitStorage(kitStorage());
    };
    // The token is read once, when the seat is opened.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // A learner's or observer's seat in a group room also switches off, locally, the audio, video and screen of everybody but the host.
  useEffect(() => {
    if (!meeting || !hostOnly) return;
    return silenceOthers(meeting as unknown as SilenceableMeeting, hostRef);
  }, [meeting, hostOnly, hostRef]);

  // One seat, one way out: the Leave button, the component going away and the page being hidden or closed all leave the meeting.
  useEffect(() => {
    if (!meeting) return;
    const bound = bindLeave(meeting, {
      storage: kitStorage(),
      onPageHide: (listener) => {
        window.addEventListener("pagehide", listener);
        return () => window.removeEventListener("pagehide", listener);
      },
    });
    registerLeave(bound.leave);
    const left = () => leftRef.current();
    meeting.self.on("roomLeft", left);
    return () => {
      meeting.self.removeListener("roomLeft", left);
      registerLeave(null);
      bound.dispose();
    };
  }, [meeting, registerLeave]);

  return (
    <div className="h-[70dvh] min-h-96 overflow-hidden rounded-3xl border bg-card" role="region" aria-label={label} data-testid="realtime-room">
      <RealtimeKitProvider
        value={kitMeeting}
        fallback={
          <p role="status" className="p-6 text-sm text-muted-foreground">
            {connecting}
          </p>
        }
      >
        <RtkMeeting meeting={kitMeeting} mode="fill" showSetupScreen config={config} loadConfigFromPreset={false} leaveOnUnmount overrides={CLASSROOM_OVERRIDES} style={{ height: "100%", width: "100%" }} />
      </RealtimeKitProvider>
    </div>
  );
}
