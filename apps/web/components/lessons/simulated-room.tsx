"use client";

import { FlaskConicalIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useWhen } from "./hooks";

/**
 * The placeholder room of a local or test setup (the API's `SIMULATED` provider hands out a seat but no room exists): it says
 * plainly that nothing is live, shows the seat's role and when it ends, and never shows the token.
 */
export function SimulatedRoom({ role, expiresAt }: { role: string | undefined; expiresAt: string | undefined }) {
  const t = useTranslations("lessons.classroom");
  const when = useWhen();
  const ends = expiresAt ? when.clock(expiresAt) : "";
  return (
    <div className="flex min-h-72 flex-col items-center justify-center gap-3 rounded-3xl border border-dashed bg-muted/40 p-8 text-center" role="region" aria-label={t("roomLabel")} data-testid="simulated-room" data-role={role}>
      <span aria-hidden className="grid size-14 place-items-center rounded-2xl bg-accent">
        <FlaskConicalIcon className="size-7 text-primary" />
      </span>
      <h2 className="text-xl font-bold">{t("simulatedTitle")}</h2>
      <p className="max-w-md text-muted-foreground">{t("simulatedBody")}</p>
      {role ? <p className="text-sm">{t("seat", { role: t(role === "HOST" ? "roles.HOST" : role === "OBSERVER" ? "roles.OBSERVER" : "roles.LEARNER") })}</p> : null}
      {ends ? <p className="text-sm text-muted-foreground">{t("seatEnds", { time: ends })}</p> : null}
    </div>
  );
}
