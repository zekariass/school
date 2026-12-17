"use client";

import { CalendarIcon, HandCoinsIcon, ImageIcon, MapPinIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { MediaImage } from "@/components/media/media-image";
import { TutorPhoto, VerifiedBadge } from "@/components/tutor-directory/profile-view";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { enrolHref, groupClassHref } from "@/lib/groups/rules";
import type { GroupClassCardModel } from "@/lib/tutoring/group-classes";
import { useMoneyText } from "./service-kind";

/**
 * One group class in the grid: image, title, price per session, length, who it is for, the tutor and the next weekly times. It
 * takes a view model (`GroupClassCardModel`). The picture is a THUMB rendition in the list (the approved image only: the API sends
 * no other); the VERIFIED badge shows only when the tutor is verified; there are no ratings. The title leads to the class and a
 * weekly time with places left leads to enrolling in that time (the address holds the class id and the weekly time's id only); a
 * full time, or one sent without an id, is text. `onlyTutor` offers "only this tutor's classes" (the search's tutor filter).
 */
export function GroupClassCard({ model, onlyTutor }: { model: GroupClassCardModel; onlyTutor?: (tutor: { id: string; name: string }) => void }) {
  const t = useTranslations("tutoring.groups.card");
  const money = useMoneyText();
  const price = money(model.pricePerSession);
  const href = groupClassHref(model.id);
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
        <h3 className="text-lg leading-snug font-bold break-words">
          <Link href={href} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
            {model.title}
          </Link>
        </h3>
        {model.home ? (
          <div className="flex flex-col gap-1 text-sm" data-testid="group-card-home">
            {model.areaName ? (
              <p className="flex items-center gap-1.5 text-muted-foreground">
                <MapPinIcon className="size-4 shrink-0 text-primary" aria-hidden />
                {t("heldIn", { area: model.areaName })}
              </p>
            ) : null}
            <p className="flex items-start gap-1.5">
              <HandCoinsIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
              {price ? t("priceInformative", { amount: price }) : t("priceArranged")}
            </p>
          </div>
        ) : null}
        <p className="text-sm text-muted-foreground">
          {[!model.home && price ? t("perSession", { amount: price }) : "", model.sessionMinutes ? t("minutes", { minutes: model.sessionMinutes }) : "", model.levels ?? ""].filter(Boolean).join(" · ")}
        </p>
        {model.subject ? <p className="text-sm text-muted-foreground">{model.subject}</p> : null}
        <div className="flex items-center gap-3">
          <TutorPhoto mediaId={model.tutor.photoMediaId} name={model.tutor.name} size="small" />
          <div className="flex min-w-0 flex-col gap-1">
            <p className="font-semibold break-words">{model.tutor.name}</p>
            {model.tutor.verified ? <VerifiedBadge /> : null}
            {onlyTutor && model.tutor.id ? (
              <button
                type="button"
                className="inline-flex min-h-11 w-fit items-center text-sm font-medium text-primary underline-offset-4 hover:underline"
                onClick={() => onlyTutor({ id: model.tutor.id ?? "", name: model.tutor.name })}
                data-testid="only-this-tutor"
              >
                {t("onlyTutor")}
              </button>
            ) : null}
          </div>
        </div>
        {model.nextTimes.length > 0 ? (
          <div className="flex flex-col gap-1.5">
            <p className="flex items-center gap-1.5 text-sm font-medium">
              <CalendarIcon className="size-4 text-primary" aria-hidden />
              {t("pickATime")}
            </p>
            <ul className="flex flex-wrap gap-2">
              {model.nextTimes.map((time, index) => (
                <li key={`${time.label}-${time.sectionId ?? index}`}>
                  {time.sectionId && !time.full ? (
                    <Link href={enrolHref(model.id, time.sectionId)} className="inline-flex min-h-11 items-center rounded-full border px-3 py-1 text-sm hover:bg-muted" data-testid="time-chip-link">
                      {time.label}
                    </Link>
                  ) : (
                    <span className="inline-flex min-h-11 items-center rounded-full border border-dashed px-3 py-1 text-sm text-muted-foreground" data-testid="time-chip-text">
                      {time.label}
                    </span>
                  )}
                </li>
              ))}
            </ul>
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}
