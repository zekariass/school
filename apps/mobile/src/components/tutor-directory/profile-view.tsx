import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState, type ReactNode } from 'react';
import { Pressable, Share, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { problemOf } from '@/lib/api-error';
import { formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL, PROFICIENCY_LABEL } from '@/lib/tutor-directory/labels';
import { clockTime, dayName, localName } from '@/lib/tutor-directory/model';
import { useCurriculum } from '@/lib/tutor-directory/queries';
import type { DirectoryProfile, LocationView, ProfileService, Qualification } from '@/lib/tutor-directory/types';
import { groupByLevel, individualServices, isLongText, pricesByLength, serviceKind, splitQualifications, tutorShareUrl } from '@/lib/tutoring/lessons';
import { QUALIFICATION_LABEL } from '@/lib/tutoring/labels';
import { useSaved } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProfileReviews } from '../reviews/profile-reviews';
import { RatingSummary } from '../reviews/rating-summary';
import { KindLine } from '../tutoring/service-kind';
import { Button, Card, Text } from '../ui';

import { TutorPhoto, VerifiedMark } from './parts';

/** The site's own address, set where the web is served (`EXPO_PUBLIC_WEB_URL`); without it the Share button is not offered. */
const WEB_URL = process.env.EXPO_PUBLIC_WEB_URL;
/** Lines of the bio shown before "Read more". */
const BIO_LINES = 5;

/**
 * One public profile as the API sent it: header with Save and Share, About, the lessons offered (one block per service with its
 * prices and lengths), Subjects and grades (expandable per level), Education and certifications (the API's VERIFIED ones: type,
 * title, institution, year; never a document), Languages and the places (areas only, never an address). Plain text only; there is
 * no contact detail. The rating, "recently booked" and the paged reviews appear only where the API sent a rating. Booking is the sticky bar below the scroll (`components/tutoring/booking-bar.tsx`).
 */
export function ProfileView({ profile }: { profile: DirectoryProfile }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const languages = profile.languages ?? [];
  const locations = profile.locations ?? [];
  const availability = profile.availability ?? [];
  const services = individualServices(profile.services);
  const { education, certifications } = splitQualifications(profile.qualifications);
  const zones = [...new Set(availability.map((slot) => slot.timeZone ?? ''))].filter(Boolean);

  return (
    <View style={{ gap: spacing[4] }}>
      <View style={{ flexDirection: 'row', gap: spacing[4], alignItems: 'center' }}>
        <TutorPhoto mediaId={profile.photoMediaId} name={profile.displayName ?? ''} large />
        <View style={{ flex: 1, gap: spacing[1] }}>
          <Text variant="title">{profile.displayName}</Text>
          {profile.verified ? <VerifiedMark /> : null}
          {profile.yearsExperience !== undefined ? <Text variant="caption">{t('tutorDirectory.years', { years: profile.yearsExperience })}</Text> : null}
          {/* Only what the API sent: a missing value says nothing (the booking bar may still offer a lesson). */}
          {profile.settings?.acceptingLearners === true ? <Text variant="caption" style={{ color: colors.success }}>{t('tutorDirectory.accepting.yes')}</Text> : null}
          {profile.settings?.acceptingLearners === false ? <Text variant="caption">{t('tutorDirectory.accepting.no')}</Text> : null}
          <RatingSummary rating={profile.rating} recentlyBooked={profile.recentlyBooked} />
        </View>
      </View>
      <HeaderActions tutorId={profile.tutorId} name={profile.displayName ?? ''} saved={profile.saved} />
      {profile.headline ? <Text variant="heading">{profile.headline}</Text> : null}

      {profile.bio ? (
        <Section title={t('tutorDirectory.profile.about')}>
          <Bio text={profile.bio} />
        </Section>
      ) : null}

      <Section title={t('mobile.tutoring.profile.lessons')}>
        {services.length === 0 ? <Text tone="muted">{t('mobile.tutoring.profile.noServices')}</Text> : null}
        {services.map((service, index) => (
          <ServiceBlock key={service.id ?? index} service={service} />
        ))}
      </Section>

      <SubjectsSection profile={profile} />

      {education.length > 0 ? (
        <Section title={t('mobile.tutoring.profile.education')}>
          {education.map((item, index) => (
            <QualificationRow key={index} item={item} />
          ))}
        </Section>
      ) : null}
      {certifications.length > 0 ? (
        <Section title={t('mobile.tutoring.profile.certifications')}>
          {certifications.map((item, index) => (
            <QualificationRow key={index} item={item} />
          ))}
        </Section>
      ) : null}

      {languages.length > 0 ? (
        <Section title={t('tutorDirectory.profile.languages')}>
          {languages.map((language) => (
            <Text key={language.languageCode}>
              {[languageLabel(language.languageCode ?? '', locale), language.proficiency ? t(PROFICIENCY_LABEL[language.proficiency]) : null].filter(Boolean).join(' · ')}
            </Text>
          ))}
        </Section>
      ) : null}

      <Section title={t('tutorDirectory.profile.places')}>
        {locations.length === 0 ? <Text tone="muted">{t('tutorDirectory.profile.noPlaces')}</Text> : null}
        {locations.map((location) => (
          <Place key={location.id} location={location} />
        ))}
      </Section>

      {availability.length > 0 ? (
        <Section title={t('tutorDirectory.profile.availability')}>
          {availability.map((slot) => (
            <Text key={slot.id}>
              {`${dayName(slot.dayOfWeek ?? 1, locale)} ${clockTime(slot.startTime)} – ${clockTime(slot.endTime)}`}
              {zones.length > 1 ? ` (${slot.timeZone})` : ''}
            </Text>
          ))}
          {zones.length === 1 ? <Text variant="caption">{t('tutorDirectory.profile.zone', { zone: zones[0]! })}</Text> : null}
          <Text variant="caption">{t('tutorDirectory.profile.availabilityNote')}</Text>
        </Section>
      ) : null}

      {/* M50: only while the API sent a rating (its minimums are met and reviews are on): the section is neither asked for nor drawn otherwise. */}
      <ProfileReviews tutorId={profile.tutorId} rating={profile.rating} />
    </View>
  );
}

/** Save (the heart, with its word) and Share (the system share sheet with the web link: the tutor id only). */
function HeaderActions({ tutorId, name, saved: initial }: { tutorId: string | undefined; name: string; saved: boolean | undefined }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const { saved, busy, error, toggle } = useSaved(tutorId, initial);
  const problem = problemOf(error);
  const url = tutorShareUrl(WEB_URL, locale, tutorId);
  return (
    <>
    <View style={{ flexDirection: 'row', gap: spacing[2] }}>
      <View style={{ flex: 1 }}>
        <Button
          variant="secondary"
          size="medium"
          label={t(saved ? 'mobile.tutoring.profile.saved' : 'mobile.tutoring.profile.save')}
          accessibilityLabel={t(saved ? 'mobile.tutoring.save.remove' : 'mobile.tutoring.save.add', { name })}
          accessibilityState={{ selected: saved, disabled: busy, busy }}
          disabled={busy}
          onPress={toggle}
        />
      </View>
      {url ? (
        <View style={{ flex: 1 }}>
          <Button variant="secondary" size="medium" label={t('mobile.tutoring.profile.share')} onPress={() => void Share.share({ message: url }).catch(() => undefined)} />
        </View>
      ) : null}
    </View>
    {error ? (
      <Text variant="caption" tone="destructive" accessibilityRole="alert">
        {problem?.detail ?? t('mobile.tutoring.save.failed')}
      </Text>
    ) : null}
    </>
  );
}

/** The bio folded to a few lines with "Read more" when it is long (display only: the full text is what a screen reader reads). */
function Bio({ text }: { text: string }) {
  const t = useTranslations();
  const { spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(false);
  const long = isLongText(text);
  return (
    <View style={{ gap: spacing[1] }}>
      <Text numberOfLines={long && !open ? BIO_LINES : undefined}>{text}</Text>
      {long ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t(open ? 'mobile.tutoring.profile.readLess' : 'mobile.tutoring.profile.readMore')}
          accessibilityState={{ expanded: open }}
          onPress={() => setOpen((value) => !value)}
          hitSlop={6}
          style={{ alignSelf: 'flex-start', minHeight: minTouchTarget, justifyContent: 'center' }}>
          <Text variant="label" tone="primary">
            {t(open ? 'mobile.tutoring.profile.readLess' : 'mobile.tutoring.profile.readMore')}
          </Text>
        </Pressable>
      ) : null}
    </View>
  );
}

function ServiceBlock({ service }: { service: ProfileService }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const places = (service.areas ?? []).map((location) => [location.neighbourhood, localName(location.area?.name, locale)].filter(Boolean).join(', ')).filter(Boolean);
  const ages = (service.ageGroups ?? []).map((group) => t(AGE_LABEL[group]));
  return (
    <View style={{ gap: spacing[1] }}>
      <KindLine kind={serviceKind(service)} />
      {service.description ? <Text>{service.description}</Text> : null}
      {pricesByLength(service.prices).map((price) =>
        price.priceMinor !== undefined && price.currencyCode ? (
          <Text key={price.durationMinutes} variant="label">
            {t('mobile.tutoring.profile.priceLine', { minutes: price.durationMinutes ?? 0, amount: formatMoney(price.priceMinor, price.currencyCode, locale) })}
          </Text>
        ) : null,
      )}
      {service.deliveryMode === 'HOME' ? <Text variant="caption">{t('mobile.tutoring.profile.homePayment')}</Text> : null}
      {ages.length > 0 ? <Text variant="caption">{`${t('tutorDirectory.profile.ages')}: ${ages.join(', ')}`}</Text> : null}
      {service.minNoticeHours !== undefined || service.bookingHorizonDays !== undefined ? (
        <Text variant="caption">
          {[
            service.minNoticeHours ? t('mobile.tutoring.profile.notice', { hours: service.minNoticeHours }) : null,
            service.bookingHorizonDays ? t('mobile.tutoring.profile.horizon', { days: service.bookingHorizonDays }) : null,
          ]
            .filter(Boolean)
            .join(' · ')}
        </Text>
      ) : null}
      {places.length > 0 ? <Text variant="caption">{`${t('mobile.tutoring.profile.homeAreas')}: ${places.join(' · ')}`}</Text> : null}
      {service.travelDescription ? <Text variant="caption">{service.travelDescription}</Text> : null}
    </View>
  );
}

/** Subjects grouped under each level they are taught at, each level expandable; one flat list while the levels are not known. */
function SubjectsSection({ profile }: { profile: DirectoryProfile }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const curriculum = useCurriculum();
  const subjects = profile.subjects ?? [];
  const versionOf = (id: string | undefined) => (curriculum.data?.subjects ?? []).find((subject) => subject.id === id)?.versionId;
  const { groups, withoutLevel } = groupByLevel(subjects, curriculum.data?.levels, versionOf, locale);
  return (
    <Section title={t('mobile.tutoring.profile.subjects')}>
      {subjects.length === 0 ? <Text tone="muted">{t('tutorDirectory.profile.noSubjects')}</Text> : null}
      {groups.map((group) => (
        <Expandable key={group.key} title={group.name}>
          {group.subjects.map((name) => (
            <Text key={name}>{name}</Text>
          ))}
        </Expandable>
      ))}
      {withoutLevel.length > 0 ? (
        <Expandable title={t('mobile.tutoring.profile.otherSubjects')} startOpen={groups.length === 0}>
          {withoutLevel.map((name) => (
            <Text key={name}>{name}</Text>
          ))}
        </Expandable>
      ) : null}
    </Section>
  );
}

function Expandable({ title, children, startOpen = false }: { title: string; children: ReactNode; startOpen?: boolean }) {
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(startOpen);
  return (
    <View style={{ borderRadius: radiusRoles.control, borderWidth: 1, borderColor: colors.border, overflow: 'hidden' }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={title}
        accessibilityState={{ expanded: open }}
        onPress={() => setOpen((current) => !current)}
        style={{ minHeight: minTouchTarget, flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingHorizontal: spacing[4], backgroundColor: colors.raised }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: open ? 'minus' : 'plus', android: open ? 'remove' : 'add', web: open ? 'remove' : 'add' } as SymbolViewProps['name']} size={16} tintColor={colors.brand} />
        </View>
        <Text variant="label" style={{ flex: 1 }}>
          {title}
        </Text>
      </Pressable>
      {open ? <View style={{ padding: spacing[4], gap: spacing[1] }}>{children}</View> : null}
    </View>
  );
}

function QualificationRow({ item }: { item: Qualification }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: 2 }}>
      <Text variant="label">{item.title}</Text>
      {item.institution ? <Text>{item.institution}</Text> : null}
      <Text variant="caption">{[item.type ? t(QUALIFICATION_LABEL[item.type]) : null, item.yearAwarded !== undefined ? String(item.yearAwarded) : null].filter(Boolean).join(' · ')}</Text>
      <View style={{ height: spacing[1] }} />
    </View>
  );
}

/** Area level only, nearest first: never an address. */
function Place({ location }: { location: LocationView }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const names = [location.neighbourhood, localName(location.area?.name, locale), ...(location.parents ?? []).map((parent) => localName(parent.name, locale))].filter(Boolean);
  return <Text>{[names.join(', '), location.primary ? t('tutorDirectory.mainPlace') : null].filter(Boolean).join(' · ')}</Text>;
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <Card>
      <Text variant="heading" accessibilityRole="header">
        {title}
      </Text>
      {children}
    </Card>
  );
}
