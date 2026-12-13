import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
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
import { Button, Card, Tag, TagRow, Text } from '../ui';

import { TutorPhoto, VerifiedMark, useStartingPriceText } from './parts';

const LANGUAGE_ICON = { ios: 'globe', android: 'language' } as const;
const DAYS_ICON = { ios: 'calendar', android: 'calendar_month' } as const;
const AREA_ICON = { ios: 'mappin.and.ellipse', android: 'location_on' } as const;

/**
 * One search result, compact enough to compare a few tutors on one screen, with only what the API's card holds: photo, name, the
 * VERIFIED mark only when the API says so, the rating and "recently booked" only where the API sent them (`RatingSummary` draws
 * nothing otherwise, never a zero), the years of experience, the headline, the subjects (tags in the brand tint), the kinds of
 * lesson and the languages (plain tags), the days and areas, and the starting price with its length. The heart saves the tutor;
 * the name and "Choose tutor" open the profile (the route holds the tutor id only), where the booking bar and the first message
 * live.
 */
export function TutorCard({ card }: { card: DirectoryCard }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const price = useStartingPriceText()(card);
  const subjects = cardSubjects(card, locale);
  const kinds = cardKinds(card.services);
  const days = availableDaysSummary(card.availableDays);
  const areas = (card.areas ?? []).map((area) => localName(area.name, locale)).filter(Boolean);
  const languages = (card.languages ?? []).map((code) => languageLabel(code, locale));
  const tutorId = card.tutorId;
  const name = card.displayName ?? '';
  const open = () => tutorId && router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } });
  const daysText = days.days.length > 0 ? (days.all ? t('mobile.tutoring.card.everyDay') : t('mobile.tutoring.card.availableOn', { days: days.days.map((day) => dayShort(day, locale)).join(', ') })) : null;

  return (
    <Card style={{ padding: spacing[4] }}>
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <Pressable accessibilityRole="link" accessibilityLabel={t('mobile.tutoring.chooseNamed', { name })} disabled={!tutorId} onPress={open} style={{ flex: 1, flexDirection: 'row', gap: spacing[3] }}>
          <TutorPhoto mediaId={card.photoMediaId} name={name} />
          <View style={{ flex: 1, gap: spacing[1] }}>
            <Text variant="heading" numberOfLines={2}>
              {name}
            </Text>
            {card.verified ? (
              <View style={{ flexDirection: 'row' }}>
                <VerifiedMark />
              </View>
            ) : null}
            <RatingSummary rating={card.rating} recentlyBooked={card.recentlyBooked} />
            {card.yearsExperience !== undefined ? <Text variant="caption">{t('tutorDirectory.years', { years: card.yearsExperience })}</Text> : null}
          </View>
        </Pressable>
        <SaveButton tutorId={tutorId} name={name} saved={card.saved} />
      </View>

      {card.headline ? <Text numberOfLines={2}>{card.headline}</Text> : null}

      {subjects.length > 0 ? (
        <TagRow>
          {subjects.map((subject) => (
            <Tag
              key={subject.name}
              tone="primary"
              label={[subject.name, subject.from ? (subject.to ? t('tutorDirectory.profile.levelRange', { from: subject.from, to: subject.to }) : subject.from) : null].filter(Boolean).join(' · ')}
            />
          ))}
        </TagRow>
      ) : null}

      {kinds.length > 0 || languages.length > 0 ? (
        <TagRow>
          {kinds.map((kind) => (
            <Tag key={kind} icon={KIND_ICON[kind]} label={t(KIND_LABEL[kind])} />
          ))}
          {languages.length > 0 ? <Tag icon={LANGUAGE_ICON} label={languages.join(' · ')} /> : null}
        </TagRow>
      ) : null}

      {daysText ? <Fact icon={DAYS_ICON} text={daysText} /> : null}
      {areas.length > 0 ? <Fact icon={AREA_ICON} text={areas.join(' · ')} /> : null}

      <View style={{ height: 1, backgroundColor: colors.border }} />

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <View style={{ flex: 1, gap: 2 }}>
          <Text variant="label" style={{ fontSize: 16, lineHeight: 22 }}>
            {price}
          </Text>
          <Text variant="caption">{t(card.acceptingLearners ? 'tutorDirectory.accepting.yes' : 'tutorDirectory.accepting.no')}</Text>
        </View>
        <Button fullWidth={false} label={t('mobile.tutoring.choose')} accessibilityLabel={t('mobile.tutoring.chooseNamed', { name })} disabled={!tutorId} onPress={open} />
      </View>
    </Card>
  );
}

/** One fact of the card (days, areas) with its icon (decoration). */
function Fact({ icon, text }: { icon: { ios: string; android: string }; text: string }) {
  const { colors, spacing } = useAppTheme();
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={16} tintColor={colors.mutedForeground} />
      </View>
      <Text variant="caption" style={{ flex: 1 }}>
        {text}
      </Text>
    </View>
  );
}
