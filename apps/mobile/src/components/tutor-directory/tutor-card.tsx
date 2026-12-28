import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ratingLine } from '@/lib/reviews/rules';
import type { DirectoryRating } from '@/lib/reviews/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { cardSubjects, firstWithMore } from '@/lib/tutoring/lessons';
import type { DirectoryCard } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { SaveButton } from '../tutoring/save-button';
import { DividedFrame, Text } from '../ui';

import { TutorPhoto, VerifiedSeal, useStartingPriceText } from './parts';

/** Subjects named in a row; the rest are one "+N" (all of them are on the profile). */
const SUBJECTS_SHOWN = 2;

/** Every list of tutors (search, saved): one rounded panel, a row per tutor, hairlines between them. */
export function TutorList({ cards, label }: { cards: readonly DirectoryCard[]; label: string }) {
  if (cards.length === 0) return null;
  return (
    <View accessibilityLabel={label}>
      <DividedFrame>
        {cards.map((card) => (
          <TutorRow key={card.tutorId} card={card} />
        ))}
      </DividedFrame>
    </View>
  );
}

/**
 * One tutor, with only what the API's card holds: a round photo, the name with the VERIFIED seal only when the API says so, one
 * muted line of subjects (the headline without any), one with the starting price and the years of experience, the rating only
 * where the API sent it (never a zero), and "not accepting new learners" only when that is so. Headline, kinds of lesson, days
 * and areas are on the profile. The whole row opens the profile (the route holds the tutor id only); the heart saves the tutor.
 * For screen readers the row is not one element: the name is the link to the profile and the heart its own button.
 */
function TutorRow({ card }: { card: DirectoryCard }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const price = useStartingPriceText()(card);
  const tutorId = card.tutorId;
  const name = card.displayName ?? '';
  const open = () => tutorId && router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } });
  const { shown, more } = firstWithMore(cardSubjects(card, locale), SUBJECTS_SHOWN);
  const subjects = [
    ...shown.map((subject) =>
      [subject.name, subject.from ? (subject.to ? t('tutorDirectory.profile.levelRange', { from: subject.from, to: subject.to }) : subject.from) : null].filter(Boolean).join(' · '),
    ),
    more > 0 ? t('mobile.tutoring.card.moreSubjects', { count: more }) : null,
  ]
    .filter(Boolean)
    .join(', ');
  const about = subjects || card.headline;
  const terms = [price, card.yearsExperience !== undefined ? t('mobile.tutoring.card.experience', { years: card.yearsExperience }) : null].filter(Boolean).join(' · ');

  return (
    <Pressable
      accessible={false}
      accessibilityRole="link"
      disabled={!tutorId}
      onPress={open}
      style={({ pressed }) => ({ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3], backgroundColor: pressed ? colors.pressed : 'transparent' })}>
      <TutorPhoto compact mediaId={card.photoMediaId} name={name} />
      <View style={{ flex: 1, gap: 2 }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1] }}>
          <Pressable accessibilityRole="link" accessibilityLabel={t('mobile.tutoring.openNamed', { name })} disabled={!tutorId} onPress={open} hitSlop={{ top: 8, bottom: 8 }} style={{ flexShrink: 1 }}>
            <Text variant="heading" numberOfLines={1}>
              {name}
            </Text>
          </Pressable>
          {card.verified ? <VerifiedSeal /> : null}
        </View>
        {about ? (
          <Text variant="caption" numberOfLines={1}>
            {about}
          </Text>
        ) : null}
        <Text variant="caption" numberOfLines={2}>
          {terms}
        </Text>
        <RowRating rating={card.rating} />
        {card.acceptingLearners === false ? <Text variant="caption">{t('tutorDirectory.accepting.no')}</Text> : null}
      </View>
      <SaveButton tutorId={tutorId} name={name} saved={card.saved} />
    </Pressable>
  );
}

/** Amber stars, the average and the number of reviews, exactly as the API sent them; nothing without a rating. */
function RowRating({ rating }: { rating: DirectoryRating | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const line = ratingLine(rating, undefined);
  if (!line?.average) return null;
  return (
    <View
      accessible
      accessibilityLabel={line.count !== null ? t('mobile.reviews.summary.label', { average: line.average, count: line.count }) : t('mobile.reviews.stars.rated', { rating: line.average })}
      style={{ flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: spacing[2] }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ flexDirection: 'row', gap: 2 }}>
        {[1, 2, 3, 4, 5].map((n) => (
          <SymbolView
            key={n}
            name={{ ios: n <= line.stars ? 'star.fill' : 'star', android: n <= line.stars ? 'star' : 'star_border', web: n <= line.stars ? 'star' : 'star_border' } as SymbolViewProps['name']}
            size={14}
            tintColor={colors.warningFill}
          />
        ))}
      </View>
      <Text variant="label">{line.average}</Text>
      {line.count !== null ? <Text variant="caption">{t('mobile.reviews.summary.count', { count: line.count })}</Text> : null}
    </View>
  );
}
