"use client";

import { CalendarIcon, ImageIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { MediaImage } from "@/components/media/media-image";
import { TutorPhoto, VerifiedBadge } from "@/components/tutor-directory/profile-view";
import { Card, CardContent } from "@/components/ui/card";
import type { GroupClassCardModel } from "@/lib/tutoring/group-classes";
import { useMoneyText } from "./service-kind";

/**
 * One group class in the grid: image, title, price per session, length, grades, the tutor and the next weekly times. It takes a
 * view model (`GroupClassCardModel`), so the group classes milestone only maps its answer into it. The picture is a THUMB
 * rendition in the list; the VERIFIED badge shows only when the tutor is verified; there are no ratings.
 */
export function GroupClassCard({ model }: { model: GroupClassCardModel }) {
  const t = useTranslations("tutoring.groups.card");
  const money = useMoneyText();
  const price = money(model.pricePerSession);
  return (
    <Card data-testid="group-class-card">
      <CardContent className="flex flex-col gap-3">
        <div className="aspect-video overflow-hidden rounded-2xl bg-muted">
          <MediaImage
            mediaId={model.imageMediaId}
            variant="THUMB"
            alt={t("imageAlt", { title: model.title })}
            width={400}
            height={225}
            className="size-full object-cover"
            fallback={
              <span className="grid size-full place-items-center">
                <ImageIcon className="size-10 text-muted-foreground" aria-hidden />
              </span>
            }
          />
        </div>
        <h3 className="text-lg leading-snug font-bold break-words">{model.title}</h3>
        <p className="text-sm text-muted-foreground">
          {[price ? t("perSession", { amount: price }) : "", model.sessionMinutes ? t("minutes", { minutes: model.sessionMinutes }) : "", model.levels ?? ""].filter(Boolean).join(" · ")}
        </p>
        <div className="flex items-center gap-3">
          <TutorPhoto mediaId={model.tutor.photoMediaId} name={model.tutor.name} size="small" />
          <div className="flex min-w-0 flex-col gap-1">
            <p className="font-semibold break-words">{model.tutor.name}</p>
            {model.tutor.verified ? <VerifiedBadge /> : null}
          </div>
        </div>
        {model.nextTimes.length > 0 ? (
          <div className="flex flex-col gap-1.5">
            <p className="flex items-center gap-1.5 text-sm font-medium">
              <CalendarIcon className="size-4 text-primary" aria-hidden />
              {t("pickATime")}
            </p>
            <ul className="flex flex-wrap gap-2">
              {model.nextTimes.map((time) => (
                <li key={time} className="rounded-full border px-3 py-1 text-sm">
                  {time}
                </li>
              ))}
            </ul>
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}
