import { router } from 'expo-router';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { dayShort, localName } from '@/lib/tutor-directory/model';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { availableDaysSummary, cardKinds, cardSubjects, firstWithMore } from '@/lib/tutoring/lessons';
import type { DirectoryCard } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { RatingSummary } from '../reviews/rating-summary';
import { KIND_ICON } from '../tutoring/service-kind';
import { SaveButton } from '../tutoring/save-button';
import { Tag, TagRow, Text } from '../ui';

import { TutorPhoto, VerifiedSeal, useStartingPriceText } from './parts';

/** Subject tags on a card; the rest are one "+N" (all of them are on the profile). */
const SUBJECT_TAGS = 2;

/**
 * One search result, small enough to compare about three tutors on one screen, with only what the API's card holds: photo, name
 * with the VERIFIED seal only when the API says so, the starting price with its length, a one-line headline, at most two subjects
 * (tags in the brand tint) and "+N", the kinds of lesson (icon tags, named for screen readers), the rating (with its count) and the
 * years of experience side by side (the rating only where the API sent it: `RatingSummary` draws nothing otherwise, never a zero;
 * "recently booked" stays on the profile), one line with the days and areas (languages are on the profile), and "not accepting
 * new learners" only when that is so. The whole card opens the profile (the route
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
  const tutorId = card.tutorId;
  const name = card.displayName ?? '';
  const open = () => tutorId && router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } });
  const { shown: shownSubjects, more: moreSubjects } = firstWithMore(subjects, SUBJECT_TAGS);
  const facts = [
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
            <Pressable accessibilityRole="link" accessibilityLabel={t('mobile.tutoring.openNamed', { name })} disabled={!tutorId} onPress={open} style={{ flexShrink: 1 }}>
              <Text variant="label" numberOfLines={1} style={{ fontSize: 17, lineHeight: 22 }}>
                {name}
              </Text>
            </Pressable>
            {card.verified ? <VerifiedSeal /> : null}
          </View>
          <Text variant="label" tone="primary">
            {price}
          </Text>
        </View>
        <SaveButton tutorId={tutorId} name={name} saved={card.saved} />
      </View>

      {card.headline ? <Text numberOfLines={1}>{card.headline}</Text> : null}

      {subjects.length > 0 || kinds.length > 0 ? (
        <TagRow>
          {shownSubjects.map((subject) => (
            <Tag
              key={subject.name}
              tone="primary"
              label={[subject.name, subject.from ? (subject.to ? t('tutorDirectory.profile.levelRange', { from: subject.from, to: subject.to }) : subject.from) : null].filter(Boolean).join(' · ')}
            />
          ))}
          {moreSubjects > 0 ? <Tag label={t('mobile.tutoring.card.moreSubjects', { count: moreSubjects })} /> : null}
          {kinds.map((kind) => (
            <Tag key={kind} iconOnly icon={KIND_ICON[kind]} label={t(KIND_LABEL[kind])} />
          ))}
        </TagRow>
      ) : null}

      {card.rating || card.yearsExperience !== undefined ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[3] }}>
          <RatingSummary rating={card.rating} recentlyBooked={undefined} />
          {card.yearsExperience !== undefined ? <Text variant="caption">{t('mobile.tutoring.card.experience', { years: card.yearsExperience })}</Text> : null}
        </View>
      ) : null}

      {facts.length > 0 ? (
        <Text variant="caption" numberOfLines={1}>
          {facts.join(' · ')}
        </Text>
      ) : null}
      {card.acceptingLearners === false ? <Text variant="caption">{t('tutorDirectory.accepting.no')}</Text> : null}
    </Pressable>
  );
}
