"use client";

import { useQuery } from "@tanstack/react-query";
import { AwardIcon, BadgeCheckIcon, ChevronDownIcon, GraduationCapIcon, MapPinIcon, UserRoundIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { languageLabel } from "@school/i18n/locales";
import { MediaImage } from "@/components/media/media-image";
import { RatingSummary } from "@/components/reviews/public-reviews";
import { ServiceKindLabel, useMoneyText } from "@/components/tutoring/service-kind";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import { bioNeedsFold, showsPlaces } from "@/lib/tutor-directory/profile-rules";
import type { DirectoryProfile, DirectorySubject, LocationView } from "@/lib/tutor-directory/types";
import { clockTime, dayName, localName } from "@/lib/tutor-directory/view";
import { groupByLevel, individualServices, pricesByLength, serviceKind } from "@/lib/tutoring/services";
import type { ProfileService, Qualification } from "@/lib/tutoring/types";
import { cn } from "@/lib/utils";
import { useRateText } from "./rate-text";

/**
 * One public profile exactly as the API sent it: for the directory's profile page and for the tutor's own preview.
 * Everything the tutor wrote is plain text (React escapes it: no links, no markup). There is no contact detail and no way to
 * contact anybody from here; `actions` (save, share) is the page's own slot beside the name. Education and certifications are
 * only the qualifications a reviewer verified (type, title, institution, year: the API sends no document).
 */
export function ProfileView({
  profile,
  heading: Heading = "h1",
  showVerified = true,
  showAvailability = true,
  onOpenReviews,
  actions,
}: {
  profile: DirectoryProfile;
  heading?: "h1" | "h3";
  /** False in the tutor's preview while the API says they are not verified. */
  showVerified?: boolean;
  /**
   * False on the public profile while a booking panel is on the page: the usual weekly times are in the tutor's zone, the panel's
   * slots in the viewer's, and two time lists in two zones only confuse. The tutor's own preview keeps them.
   */
  showAvailability?: boolean;
  /** The public profile gives this when its reviews follow: the rating in the header becomes a button that leads to them. */
  onOpenReviews?: () => void;
  actions?: React.ReactNode;
}) {
  const t = useTranslations("tutorDirectory");
  const tp = useTranslations("tutors.proficiency");
  const locale = useLocale();
  const rate = useRateText()(profile.settings?.rate);
  const languages = profile.languages ?? [];
  const locations = profile.locations ?? [];
  const availability = profile.availability ?? [];
  const ageGroups = profile.settings?.ageGroups ?? [];
  const services = individualServices(profile.services);
  const qualifications = profile.qualifications ?? [];
  const zones = [...new Set(availability.map((slot) => slot.timeZone ?? ""))].filter(Boolean);
  const level = Heading === "h1" ? "h2" : "h4";

  return (
    <div className="flex flex-col gap-4" data-testid="directory-profile">
      <div className="flex flex-wrap items-start gap-4">
        <TutorPhoto mediaId={profile.photoMediaId} name={profile.displayName ?? ""} size="large" />
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <Heading className="text-title1 break-words">{profile.displayName}</Heading>
          {profile.verified && showVerified ? <VerifiedBadge /> : null}
          {profile.headline ? <p className="text-lg break-words">{profile.headline}</p> : null}
          {profile.yearsExperience !== undefined ? <p className="text-sm text-muted-foreground">{t("years", { years: profile.yearsExperience })}</p> : null}
          {/* M50: the API sends a rating and a recently-booked count only while reviews are on and the minimums are met; then nothing is drawn. */}
          <RatingSummary rating={profile.rating} recentlyBooked={profile.recentlyBooked} {...(profile.rating && onOpenReviews ? { onOpenReviews } : {})} />
        </div>
        {actions ? <div className="flex flex-wrap items-start gap-2">{actions}</div> : null}
      </div>

      {profile.bio ? (
        <Section as={level} title={t("profile.about")}>
          <Bio text={profile.bio} />
        </Section>
      ) : null}

      {services.length > 0 ? (
        <Section as={level} title={t("profile.services")}>
          <ul className="flex flex-col gap-3" data-testid="profile-services">
            {services.map((service, index) => (
              <li key={service.id ?? index}>
                <ServiceBlock service={service} />
              </li>
            ))}
          </ul>
        </Section>
      ) : null}

      <Section as={level} title={t("profile.subjectsAndGrades")}>
        <SubjectsAndLevels subjects={profile.subjects ?? []} />
      </Section>

      {qualifications.length > 0 ? (
        <Section as={level} title={t("profile.education")}>
          <QualificationList qualifications={qualifications} />
        </Section>
      ) : null}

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
          {services.length === 0 ? (
            <>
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
              <Row label={t("profile.rate")}>
                {rate ?? t("rate.notGiven")}
                <span className="block text-sm text-muted-foreground">{t("rate.note")}</span>
              </Row>
            </>
          ) : null}
          {ageGroups.length > 0 ? <Row label={t("profile.ages")}>{ageGroups.map((group) => t(`age.${group}`)).join(", ")}</Row> : null}
          {/* Only what the API sent: a missing value says nothing. */}
          {profile.settings?.acceptingLearners !== undefined ? (
            <Row label={t("profile.accepting")}>{profile.settings.acceptingLearners ? t("accepting.yes") : t("accepting.no")}</Row>
          ) : null}
        </dl>
      </Section>

      {showsPlaces({ locations, teachesInPerson: profile.settings?.teachesInPerson, services: profile.services }) ? (
        <Section as={level} title={t("profile.places")}>
          {locations.length === 0 ? (
            <Muted>{t("profile.noPlaces")}</Muted>
          ) : (
            <ul className="flex flex-col gap-1">
              {locations.map((location) => (
                <li key={location.id} className="flex items-start gap-1.5">
                  <MapPinIcon className="mt-0.5 size-4 shrink-0 text-brand" aria-hidden />
                  <span>
                    <PlaceLine location={location} />
                  </span>
                </li>
              ))}
            </ul>
          )}
        </Section>
      ) : null}

      {showAvailability ? (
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
      ) : null}
    </div>
  );
}

export function VerifiedBadge() {
  const t = useTranslations("tutorDirectory");
  return (
    <Badge variant="success" className="w-fit gap-1">
      <BadgeCheckIcon className="size-3.5" aria-hidden />
      {t("verified")}
    </Badge>
  );
}

const PHOTO_SIZES = { row: { box: "size-16 rounded-full", pixels: 64, variant: "THUMB" }, small: { box: "size-16", pixels: 64, variant: "THUMB" }, card: { box: "size-24 sm:size-28", pixels: 112, variant: "THUMB" }, large: { box: "size-32", pixels: 128, variant: "SMALL" } } as const;

/** The listing photo (a media id, read through its signed link) or a plain mark. Lists ask the THUMB rendition, only the profile asks SMALL. */
export function TutorPhoto({ mediaId, name, size }: { mediaId: string | undefined; name: string; size: keyof typeof PHOTO_SIZES }) {
  const t = useTranslations("tutorDirectory");
  const { box, pixels, variant } = PHOTO_SIZES[size];
  const fallback = <UserRoundIcon className="size-1/2 text-muted-foreground" aria-hidden />;
  return (
    <span className={cn("grid shrink-0 place-items-center overflow-hidden rounded-lg bg-muted", box)}>
      <MediaImage mediaId={mediaId} variant={variant} alt={t("photoAlt", { name })} width={pixels} height={pixels} className="size-full object-cover" fallback={fallback} />
    </span>
  );
}

/** One service of the tutor: its kind, words, subjects, lengths with prices, notice and (at home) the places and the travel note. */
function ServiceBlock({ service }: { service: ProfileService }) {
  const t = useTranslations("tutorDirectory.profile");
  const locale = useLocale();
  const money = useMoneyText();
  const prices = pricesByLength(service.prices);
  const places = (service.areas ?? []).map((place) => [place.neighbourhood, localName(place.area?.name, locale)].filter(Boolean).join(", ")).filter(Boolean);
  return (
    <div className="flex flex-col gap-2 rounded-lg border p-3" data-testid="profile-service" data-kind={serviceKind(service)}>
      <ServiceKindLabel kind={serviceKind(service)} className="inline-flex items-center gap-1.5 font-semibold" />
      {service.description ? <p className="break-words whitespace-pre-wrap">{service.description}</p> : null}
      {(service.subjects ?? []).length > 0 ? <p className="text-sm break-words text-muted-foreground">{(service.subjects ?? []).join(" · ")}</p> : null}
      {prices.length > 0 ? (
        <ul className="flex flex-wrap gap-2" aria-label={t("lengthsAndPrices")}>
          {prices.map((price) => (
            <li key={price.durationMinutes} className="rounded-md border bg-muted/40 px-3 py-1 text-sm">
              <span className="font-medium">{t("minutes", { minutes: price.durationMinutes ?? 0 })}</span> · {money(price)}
            </li>
          ))}
        </ul>
      ) : null}
      {service.deliveryMode === "HOME" ? (
        <p className="text-sm text-muted-foreground" data-testid="profile-home-payment">
          {t("homePayment")}
        </p>
      ) : null}
      {service.minNoticeHours ? <p className="text-sm text-muted-foreground">{t("notice", { hours: service.minNoticeHours })}</p> : null}
      {places.length > 0 ? <p className="text-sm text-muted-foreground">{t("servicePlaces", { places: places.join(" · ") })}</p> : null}
      {service.travelDescription ? <p className="text-sm break-words text-muted-foreground">{service.travelDescription}</p> : null}
    </div>
  );
}

/**
 * What the tutor teaches, grouped under each level (grade) it is taught at and opened one level at a time; subjects with no
 * level are listed apart. The levels between a subject's first and last come from the curriculum's own list (asked once,
 * memory only); without it a subject sits under its two ends.
 */
function SubjectsAndLevels({ subjects }: { subjects: readonly DirectorySubject[] }) {
  const t = useTranslations("tutorDirectory.profile");
  const locale = useLocale();
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const versionOf = (subjectId: string | undefined) => (curriculum.data?.subjects ?? []).find((s) => s.id === subjectId)?.versionId;
  const { groups, withoutLevel } = groupByLevel(subjects, curriculum.data?.levels, versionOf, locale);
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set());
  const base = useId();

  if (subjects.length === 0) return <Muted>{t("noSubjects")}</Muted>;
  return (
    <div className="flex flex-col gap-2" data-testid="profile-levels">
      {groups.map((group) => {
        const isOpen = open.has(group.key);
        const panel = `${base}-${group.key}`;
        return (
          <div key={group.key} className="rounded-lg border">
            <button
              type="button"
              className="flex min-h-11 w-full items-center justify-between gap-3 rounded-md px-4 text-start font-semibold focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
              aria-expanded={isOpen}
              aria-controls={panel}
              onClick={() => setOpen((current) => (current.has(group.key) ? new Set([...current].filter((k) => k !== group.key)) : new Set([...current, group.key])))}
            >
              <span className="flex items-center gap-2">
                <GraduationCapIcon className="size-4 text-brand" aria-hidden />
                {group.name}
              </span>
              <ChevronDownIcon className={cn("size-4 transition-transform motion-reduce:transition-none", isOpen && "rotate-180")} aria-hidden />
            </button>
            <ul id={panel} hidden={!isOpen} className="flex flex-col gap-1 px-4 pb-3">
              {group.subjects.map((name) => (
                <li key={name}>{name}</li>
              ))}
            </ul>
          </div>
        );
      })}
      {withoutLevel.length > 0 ? (
        <ul className="flex flex-col gap-1">
          {withoutLevel.map((name) => (
            <li key={name} className="font-medium">
              {name}
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

const EDUCATION: readonly Qualification["type"][] = ["DEGREE", "DIPLOMA"];
const CERTIFICATIONS: readonly Qualification["type"][] = ["CERTIFICATE", "TEACHING_LICENSE"];

/** Qualifications a reviewer verified, grouped as education, certifications and experience: type, title, institution, year. */
function QualificationList({ qualifications }: { qualifications: readonly Qualification[] }) {
  const t = useTranslations("tutorDirectory.profile");
  const tq = useTranslations("tutors.qualificationType");
  const groups = [
    { key: "educationGroup", items: qualifications.filter((q) => EDUCATION.includes(q.type)) },
    { key: "certificationsGroup", items: qualifications.filter((q) => CERTIFICATIONS.includes(q.type)) },
    { key: "experienceGroup", items: qualifications.filter((q) => q.type === "EXPERIENCE") },
  ] as const;
  return (
    <div className="flex flex-col gap-4" data-testid="profile-qualifications">
      {groups
        .filter((group) => group.items.length > 0)
        .map((group) => (
          <div key={group.key} className="flex flex-col gap-2">
            <p className="font-semibold">{t(group.key)}</p>
            <ul className="flex flex-col gap-3">
              {group.items.map((q, index) => (
                <li key={index} className="flex items-start gap-3">
                  <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-accent">
                    <AwardIcon className="size-5 text-brand" />
                  </span>
                  <span className="min-w-0">
                    <span className="block font-medium break-words">{q.title}</span>
                    {q.institution ? <span className="block break-words">{q.institution}</span> : null}
                    <span className="block text-sm text-muted-foreground">
                      {q.type ? tq(q.type) : ""}
                      {q.yearAwarded ? ` · ${q.yearAwarded}` : ""}
                    </span>
                  </span>
                </li>
              ))}
            </ul>
          </div>
        ))}
    </div>
  );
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

/** The tutor's own words, folded to a few lines behind "Read more" when long. Plain text: React escapes it. */
function Bio({ text }: { text: string }) {
  const t = useTranslations("tutorDirectory.profile");
  const [open, setOpen] = useState(false);
  const id = useId();
  const fold = bioNeedsFold(text);
  return (
    <>
      <p id={id} className={cn("break-words whitespace-pre-wrap", fold && !open && "line-clamp-6")} data-testid="profile-bio">
        {text}
      </p>
      {fold ? (
        <Button type="button" variant="link" className="w-fit px-0" aria-expanded={open} aria-controls={id} onClick={() => setOpen((value) => !value)} data-testid="profile-bio-toggle">
          {open ? t("showLess") : t("readMore")}
        </Button>
      ) : null}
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
