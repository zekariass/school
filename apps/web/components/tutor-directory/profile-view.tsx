"use client";

import { BadgeCheckIcon, UserRoundIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { languageLabel } from "@school/i18n/locales";
import { MediaImage } from "@/components/media/media-image";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import type { DirectoryProfile, DirectorySubject, LocationView } from "@/lib/tutor-directory/types";
import { clockTime, dayName, localName } from "@/lib/tutor-directory/view";
import { useRateText } from "./rate-text";

/**
 * One public profile exactly as the API sent it: for the directory's profile page and for the tutor's own preview.
 * Everything the tutor wrote is plain text (React escapes it: no links, no markup). There is no contact detail and no
 * way to contact anybody from here.
 */
export function ProfileView({
  profile,
  heading: Heading = "h1",
  showVerified = true,
}: {
  profile: DirectoryProfile;
  heading?: "h1" | "h3";
  /** False in the tutor's preview while the API says they are not verified. */
  showVerified?: boolean;
}) {
  const t = useTranslations("tutorDirectory");
  const tp = useTranslations("tutors.proficiency");
  const locale = useLocale();
  const rate = useRateText()(profile.settings?.rate);
  const subjects = profile.subjects ?? [];
  const languages = profile.languages ?? [];
  const locations = profile.locations ?? [];
  const availability = profile.availability ?? [];
  const ageGroups = profile.settings?.ageGroups ?? [];
  const zones = [...new Set(availability.map((slot) => slot.timeZone ?? ""))].filter(Boolean);
  const level = Heading === "h1" ? "h2" : "h4";

  return (
    <div className="flex flex-col gap-4" data-testid="directory-profile">
      <div className="flex flex-wrap items-start gap-4">
        <TutorPhoto mediaId={profile.photoMediaId} name={profile.displayName ?? ""} size="large" />
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <Heading className="text-2xl font-bold break-words">{profile.displayName}</Heading>
          {profile.verified && showVerified ? <VerifiedBadge /> : null}
          {profile.headline ? <p className="text-lg break-words">{profile.headline}</p> : null}
          {profile.yearsExperience !== undefined ? <p className="text-sm text-muted-foreground">{t("years", { years: profile.yearsExperience })}</p> : null}
        </div>
      </div>

      {profile.bio ? (
        <Section as={level} title={t("profile.about")}>
          <p className="whitespace-pre-wrap break-words">{profile.bio}</p>
        </Section>
      ) : null}

      <Section as={level} title={t("profile.subjects")}>
        {subjects.length === 0 ? (
          <Muted>{t("profile.noSubjects")}</Muted>
        ) : (
          <ul className="flex flex-col gap-1">
            {subjects.map((subject, index) => (
              <li key={index}>
                <span className="font-medium">{subject.name}</span>
                <SubjectDetail subject={subject} />
              </li>
            ))}
          </ul>
        )}
      </Section>

      {languages.length > 0 ? (
        <Section as={level} title={t("profile.languages")}>
          <ul className="flex flex-col gap-1">
            {languages.map((language) => (
              <li key={language.languageCode}>
                {languageLabel(language.languageCode ?? "", locale)}
                {language.proficiency ? <span className="text-muted-foreground"> · {tp(language.proficiency)}</span> : null}
              </li>
            ))}
          </ul>
        </Section>
      ) : null}

      <Section as={level} title={t("profile.lessons")}>
        <dl className="flex flex-col gap-3">
          <Row label={t("profile.delivery")}>
            <ul>
              {profile.settings?.teachesInPerson ? (
                <li>
                  {t("mode.IN_PERSON")}
                  {profile.settings.serviceRadiusKm ? <span className="text-muted-foreground"> · {t("profile.radius", { km: profile.settings.serviceRadiusKm })}</span> : null}
                </li>
              ) : null}
              {profile.settings?.teachesOnline ? <li>{t("mode.ONLINE")}</li> : null}
            </ul>
          </Row>
          {ageGroups.length > 0 ? <Row label={t("profile.ages")}>{ageGroups.map((group) => t(`age.${group}`)).join(", ")}</Row> : null}
          <Row label={t("profile.rate")}>
            {rate ?? t("rate.notGiven")}
            <span className="block text-sm text-muted-foreground">{t("rate.note")}</span>
          </Row>
          <Row label={t("profile.accepting")}>{profile.settings?.acceptingLearners ? t("accepting.yes") : t("accepting.no")}</Row>
        </dl>
      </Section>

      <Section as={level} title={t("profile.places")}>
        {locations.length === 0 ? (
          <Muted>{t("profile.noPlaces")}</Muted>
        ) : (
          <ul className="flex flex-col gap-1">
            {locations.map((location) => (
              <li key={location.id}>
                <PlaceLine location={location} />
              </li>
            ))}
          </ul>
        )}
      </Section>

      <Section as={level} title={t("profile.availability")}>
        {availability.length === 0 ? (
          <Muted>{t("profile.noAvailability")}</Muted>
        ) : (
          <>
            <ul className="flex flex-col gap-1">
              {availability.map((slot) => (
                <li key={slot.id} className="flex flex-wrap gap-x-3">
                  <span className="min-w-28 font-medium">{dayName(slot.dayOfWeek ?? 1, locale)}</span>
                  <span>
                    {clockTime(slot.startTime)} – {clockTime(slot.endTime)}
                    {zones.length > 1 ? <span className="text-muted-foreground"> ({slot.timeZone})</span> : null}
                  </span>
                </li>
              ))}
            </ul>
            {zones.length === 1 ? <p className="text-sm text-muted-foreground">{t("profile.zone", { zone: zones[0]! })}</p> : null}
            <p className="text-sm text-muted-foreground">{t("profile.availabilityNote")}</p>
          </>
        )}
      </Section>
    </div>
  );
}

export function VerifiedBadge() {
  const t = useTranslations("tutorDirectory");
  return (
    <Badge className="w-fit gap-1">
      <BadgeCheckIcon className="size-3.5" aria-hidden />
      {t("verified")}
    </Badge>
  );
}

/** The listing photo (a media id, read through its signed link) or a plain mark. */
export function TutorPhoto({ mediaId, name, size }: { mediaId: string | undefined; name: string; size: "small" | "large" }) {
  const t = useTranslations("tutorDirectory");
  const pixels = size === "large" ? 128 : 64;
  const fallback = <UserRoundIcon className="size-1/2 text-muted-foreground" aria-hidden />;
  return (
    <span className={`grid shrink-0 place-items-center overflow-hidden rounded-2xl bg-muted ${size === "large" ? "size-32" : "size-16"}`}>
      <MediaImage
        mediaId={mediaId}
        variant={size === "large" ? "SMALL" : "THUMB"}
        alt={t("photoAlt", { name })}
        width={pixels}
        height={pixels}
        className="size-full object-cover"
        fallback={fallback}
      />
    </span>
  );
}

function SubjectDetail({ subject }: { subject: DirectorySubject }) {
  const t = useTranslations("tutorDirectory.profile");
  const locale = useLocale();
  const curriculum = localName(subject.curriculumSubject?.name, locale);
  const from = localName(subject.levelFrom?.name, locale);
  const to = localName(subject.levelTo?.name, locale);
  const levels = from && to && from !== to ? t("levelRange", { from, to }) : from;
  const parts = [curriculum, levels].filter(Boolean);
  return parts.length > 0 ? <span className="text-muted-foreground"> · {parts.join(" · ")}</span> : null;
}

/** The neighbourhood name, the area and what it is inside (nearest first): area level, never an address. */
function PlaceLine({ location }: { location: LocationView }) {
  const t = useTranslations("tutorDirectory");
  const locale = useLocale();
  const names = [location.neighbourhood, localName(location.area?.name, locale), ...(location.parents ?? []).map((parent) => localName(parent.name, locale))].filter(Boolean);
  return (
    <>
      {names.join(", ")}
      {location.primary ? <span className="text-muted-foreground"> · {t("mainPlace")}</span> : null}
    </>
  );
}

function Section({ title, as: Title, children }: { title: string; as: "h2" | "h4"; children: React.ReactNode }) {
  return (
    <Card>
      <CardHeader>
        <Title className="leading-tight font-semibold">{title}</Title>
      </CardHeader>
      <CardContent className="flex flex-col gap-2">{children}</CardContent>
    </Card>
  );
}

function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="grid gap-1 sm:grid-cols-[12rem_1fr]">
      <dt className="font-semibold">{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

function Muted({ children }: { children: React.ReactNode }) {
  return <p className="text-sm text-muted-foreground">{children}</p>;
}
