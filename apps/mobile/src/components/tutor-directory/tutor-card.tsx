import { router } from 'expo-router';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { dayShort, localName } from '@/lib/tutor-directory/model';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { availableDaysSummary, cardKinds, cardSubjects } from '@/lib/tutoring/lessons';
import type { DirectoryCard } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { RatingSummary } from '../reviews/rating-summary';
import { KIND_ICON } from '../tutoring/service-kind';
import { SaveButton } from '../tutoring/save-button';
import { Tag, TagRow, Text } from '../ui';

import { TutorPhoto, VerifiedSeal, useStartingPriceText } from './parts';

/**
 * One search result, small enough to compare about three tutors on one screen, with only what the API's card holds: photo, name
 * with the VERIFIED seal only when the API says so, the rating and "recently booked" only where the API sent them
 * (`RatingSummary` draws nothing otherwise, never a zero), the starting price with its length, the headline, the subjects (tags in
 * the brand tint) and the kinds of lesson (icon tags, named for screen readers), then one line with the years of experience,
 * languages, days and areas, and "not accepting new learners" only when that is so. The whole card opens the profile (the route
 * holds the tutor id only), where the booking bar and the first message live; the heart saves the tutor. For screen readers the
 * card is not one element: the name is the link to the profile and the heart its own button.
 */
export function TutorCard({ card }: { card: DirectoryCard }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radii, spacing, cardShadow, scheme } = useAppTheme();
  const price = useStartingPriceText()(card);
  const subjects = cardSubjects(card, locale);
  const kinds = cardKinds(card.services);
  const days = availableDaysSummary(card.availableDays);
  const areas = (card.areas ?? []).map((area) => localName(area.name, locale)).filter(Boolean);
  const languages = (card.languages ?? []).map((code) => languageLabel(code, locale));
  const tutorId = card.tutorId;
  const name = card.displayName ?? '';
  const open = () => tutorId && router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } });
  const facts = [
    card.yearsExperience !== undefined ? t('tutorDirectory.years', { years: card.yearsExperience }) : null,
    languages.length > 0 ? languages.join(', ') : null,
    days.days.length > 0 ? (days.all ? t('mobile.tutoring.card.everyDay') : t('mobile.tutoring.card.availableOn', { days: days.days.map((day) => dayShort(day, locale)).join(', ') })) : null,
    areas.length > 0 ? areas.join(', ') : null,
  ].filter(Boolean);

  return (
    <Pressable
      accessible={false}
      accessibilityRole="link"
      disabled={!tutorId}
      onPress={open}
      style={({ pressed }) => ({
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radii['2xl'],
        backgroundColor: pressed ? colors.muted : colors.card,
        borderWidth: scheme === 'dark' ? 1 : 0,
        borderColor: colors.border,
        boxShadow: scheme === 'dark' ? undefined : cardShadow,
      })}>
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <TutorPhoto compact mediaId={card.photoMediaId} name={name} />
        <View style={{ flex: 1, gap: 2 }}>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1] }}>
            <Pressable accessibilityRole="link" accessibilityLabel={t('mobile.tutoring.chooseNamed', { name })} disabled={!tutorId} onPress={open} style={{ flexShrink: 1 }}>
              <Text variant="label" numberOfLines={1} style={{ fontSize: 17, lineHeight: 22 }}>
                {name}
              </Text>
            </Pressable>
            {card.verified ? <VerifiedSeal /> : null}
          </View>
          <RatingSummary rating={card.rating} recentlyBooked={card.recentlyBooked} />
          <Text variant="label" tone="primary">
            {price}
          </Text>
        </View>
        <SaveButton tutorId={tutorId} name={name} saved={card.saved} />
      </View>

      {card.headline ? <Text numberOfLines={2}>{card.headline}</Text> : null}

      {subjects.length > 0 || kinds.length > 0 ? (
        <TagRow>
          {subjects.map((subject) => (
            <Tag
              key={subject.name}
              tone="primary"
              label={[subject.name, subject.from ? (subject.to ? t('tutorDirectory.profile.levelRange', { from: subject.from, to: subject.to }) : subject.from) : null].filter(Boolean).join(' · ')}
            />
          ))}
          {kinds.map((kind) => (
            <Tag key={kind} iconOnly icon={KIND_ICON[kind]} label={t(KIND_LABEL[kind])} />
          ))}
        </TagRow>
      ) : null}

      {facts.length > 0 ? (
        <Text variant="caption" numberOfLines={2}>
          {facts.join(' · ')}
        </Text>
      ) : null}
      {card.acceptingLearners === false ? <Text variant="caption">{t('tutorDirectory.accepting.no')}</Text> : null}
    </Pressable>
  );
}
