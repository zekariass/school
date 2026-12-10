"use client";

import { RealtimeKitProvider, useRealtimeKitClient } from "@cloudflare/realtimekit-react";
import { RtkMeeting } from "@cloudflare/realtimekit-react-ui";
import { useEffect } from "react";

/**
 * The provider's classroom (RealtimeKit's UI kit) inside our frame. It is loaded only on the classroom page and only in the
 * browser (`next/dynamic`, `ssr: false`: the kit defines custom elements on import). `authToken` is the seat's token from the
 * join answer: it is handed to the SDK once and kept nowhere else (no storage, address, query cache or log of ours). Nothing
 * is switched on before the person chooses it in the kit's own setup screen (`audio` and `video` start off), nothing is
 * recorded (the seat's preset has no recording permission and the platform never asks for it), and the kit's fonts come from
 * the page (no Google font is requested). `onLeft` runs when the person leaves the room.
 */
export default function RealtimeRoom({ authToken, onLeft, label }: { authToken: string; onLeft: () => void; label: string }) {
  const [meeting, initMeeting] = useRealtimeKitClient();

  useEffect(() => {
    void initMeeting({ authToken, defaults: { audio: false, video: false } });
    // The token is read once, when the seat is opened.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (!meeting) return;
    const left = () => onLeft();
    meeting.self.on("roomLeft", left);
    return () => {
      meeting.self.removeListener("roomLeft", left);
    };
  }, [meeting, onLeft]);

  return (
    <div className="h-[70dvh] min-h-96 overflow-hidden rounded-3xl border bg-card" role="region" aria-label={label} data-testid="realtime-room">
      <RealtimeKitProvider value={meeting} fallback={<p role="status" className="p-6 text-sm text-muted-foreground">…</p>}>
        <RtkMeeting meeting={meeting} mode="fill" showSetupScreen style={{ height: "100%", width: "100%" }} />
      </RealtimeKitProvider>
    </div>
  );
}
