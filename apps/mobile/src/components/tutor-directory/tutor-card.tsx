import { router } from 'expo-router';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { MODE_LABEL } from '@/lib/tutor-directory/labels';
import { localName } from '@/lib/tutor-directory/model';
import type { DirectoryCard } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';

import { TutorPhoto, VerifiedMark, useRateText } from './parts';

/** One search result, with only what the API's card holds. The route it opens holds the tutor id only. */
export function TutorCard({ card }: { card: DirectoryCard }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const formatDate = useFormatCivilDate();
  const rate = useRateText()(card.rate);
  const places = [
    card.teachesInPerson ? t(MODE_LABEL.IN_PERSON) : null,
    card.teachesOnline ? t(MODE_LABEL.ONLINE) : null,
    ...(card.areas ?? []).map((area) => localName(area.name, locale)),
  ].filter(Boolean);
  const tutorId = card.tutorId;

  return (
    <Pressable accessibilityRole="button" accessibilityLabel={card.displayName} disabled={!tutorId} onPress={() => tutorId && router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } })}>
      <Card>
        <View style={{ flexDirection: 'row', gap: spacing[3] }}>
          <TutorPhoto mediaId={card.photoMediaId} name={card.displayName ?? ''} />
          <View style={{ flex: 1, gap: spacing[1] }}>
            <Text variant="heading">{card.displayName}</Text>
            {card.verified ? <VerifiedMark /> : null}
          </View>
        </View>
        {card.headline ? <Text>{card.headline}</Text> : null}
        {(card.subjects ?? []).length > 0 ? <Text variant="label">{(card.subjects ?? []).join(' · ')}</Text> : null}
        {places.length > 0 ? <Text variant="caption">{places.join(' · ')}</Text> : null}
        {(card.languages ?? []).length > 0 ? <Text variant="caption">{(card.languages ?? []).map((code) => languageLabel(code, locale)).join(' · ')}</Text> : null}
        <Text>{[rate, card.yearsExperience !== undefined ? t('tutorDirectory.years', { years: card.yearsExperience }) : null].filter(Boolean).join(' · ')}</Text>
        <Text variant="caption">
          {[t(card.acceptingLearners ? 'tutorDirectory.accepting.yes' : 'tutorDirectory.accepting.no'), card.activeWeek ? t('tutorDirectory.activeWeek', { date: formatDate(card.activeWeek) }) : null]
            .filter(Boolean)
            .join(' · ')}
        </Text>
      </Card>
    </Pressable>
  );
}
