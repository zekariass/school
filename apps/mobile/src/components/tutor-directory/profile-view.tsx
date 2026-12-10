import type { ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL, MODE_LABEL, PROFICIENCY_LABEL } from '@/lib/tutor-directory/labels';
import { clockTime, dayName, localName } from '@/lib/tutor-directory/model';
import type { DirectoryProfile, LocationView } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';

import { TutorPhoto, VerifiedMark, useRateText } from './parts';

/** One public profile as the API sent it. Plain text only; there is no contact detail (contacting the tutor is `components/tutor-inquiries/contact-section.tsx`, below the profile). */
export function ProfileView({ profile }: { profile: DirectoryProfile }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const rate = useRateText()(profile.settings?.rate);
  const subjects = profile.subjects ?? [];
  const languages = profile.languages ?? [];
  const locations = profile.locations ?? [];
  const availability = profile.availability ?? [];
  const ages = profile.settings?.ageGroups ?? [];
  const zones = [...new Set(availability.map((slot) => slot.timeZone ?? ''))].filter(Boolean);
  const radius = profile.settings?.serviceRadiusKm;

  return (
    <View style={{ gap: spacing[4] }}>
      <TutorPhoto mediaId={profile.photoMediaId} name={profile.displayName ?? ''} large />
      <Text variant="title">{profile.displayName}</Text>
      {profile.verified ? <VerifiedMark /> : null}
      {profile.headline ? <Text variant="heading">{profile.headline}</Text> : null}
      {profile.yearsExperience !== undefined ? <Text variant="caption">{t('tutorDirectory.years', { years: profile.yearsExperience })}</Text> : null}

      {profile.bio ? (
        <Section title={t('tutorDirectory.profile.about')}>
          <Text>{profile.bio}</Text>
        </Section>
      ) : null}

      <Section title={t('tutorDirectory.profile.subjects')}>
        {subjects.length === 0 ? <Text tone="muted">{t('tutorDirectory.profile.noSubjects')}</Text> : null}
        {subjects.map((subject, index) => {
          const from = localName(subject.levelFrom?.name, locale);
          const to = localName(subject.levelTo?.name, locale);
          const levels = from && to && from !== to ? t('tutorDirectory.profile.levelRange', { from, to }) : from;
          return <Text key={index}>{[subject.name, localName(subject.curriculumSubject?.name, locale), levels].filter(Boolean).join(' · ')}</Text>;
        })}
      </Section>

      {languages.length > 0 ? (
        <Section title={t('tutorDirectory.profile.languages')}>
          {languages.map((language) => (
            <Text key={language.languageCode}>
              {[languageLabel(language.languageCode ?? '', locale), language.proficiency ? t(PROFICIENCY_LABEL[language.proficiency]) : null].filter(Boolean).join(' · ')}
            </Text>
          ))}
        </Section>
      ) : null}

      <Section title={t('tutorDirectory.profile.lessons')}>
        <Text variant="caption">{t('tutorDirectory.profile.delivery')}</Text>
        {profile.settings?.teachesInPerson ? <Text>{[t(MODE_LABEL.IN_PERSON), radius ? t('tutorDirectory.profile.radius', { km: radius }) : null].filter(Boolean).join(' · ')}</Text> : null}
        {profile.settings?.teachesOnline ? <Text>{t(MODE_LABEL.ONLINE)}</Text> : null}
        {ages.length > 0 ? (
          <>
            <Text variant="caption">{t('tutorDirectory.profile.ages')}</Text>
            <Text>{ages.map((group) => t(AGE_LABEL[group])).join(', ')}</Text>
          </>
        ) : null}
        <Text variant="caption">{t('tutorDirectory.profile.rate')}</Text>
        <Text>{rate}</Text>
        <Text variant="caption">{t('tutorDirectory.rate.note')}</Text>
        <Text variant="caption">{t('tutorDirectory.profile.accepting')}</Text>
        <Text>{t(profile.settings?.acceptingLearners ? 'tutorDirectory.accepting.yes' : 'tutorDirectory.accepting.no')}</Text>
      </Section>

      <Section title={t('tutorDirectory.profile.places')}>
        {locations.length === 0 ? <Text tone="muted">{t('tutorDirectory.profile.noPlaces')}</Text> : null}
        {locations.map((location) => (
          <Place key={location.id} location={location} />
        ))}
      </Section>

      <Section title={t('tutorDirectory.profile.availability')}>
        {availability.length === 0 ? <Text tone="muted">{t('tutorDirectory.profile.noAvailability')}</Text> : null}
        {availability.map((slot) => (
          <Text key={slot.id}>
            {`${dayName(slot.dayOfWeek ?? 1, locale)} ${clockTime(slot.startTime)} – ${clockTime(slot.endTime)}`}
            {zones.length > 1 ? ` (${slot.timeZone})` : ''}
          </Text>
        ))}
        {zones.length === 1 ? <Text variant="caption">{t('tutorDirectory.profile.zone', { zone: zones[0]! })}</Text> : null}
        {availability.length > 0 ? <Text variant="caption">{t('tutorDirectory.profile.availabilityNote')}</Text> : null}
      </Section>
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
