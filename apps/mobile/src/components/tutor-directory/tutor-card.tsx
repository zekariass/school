import { router } from 'expo-router';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { dayShort, localName } from '@/lib/tutor-directory/model';
import { availableDaysSummary, cardSubjects } from '@/lib/tutoring/lessons';
import type { DirectoryCard } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { RatingSummary } from '../reviews/rating-summary';
import { MessageTutorButton } from '../tutoring/message-tutor-button';
import { CardKinds } from '../tutoring/service-kind';
import { SaveButton } from '../tutoring/save-button';
import { Button, Card, Text } from '../ui';

import { TutorPhoto, VerifiedMark, useStartingPriceText } from './parts';

/**
 * One search result, with only what the API's card holds: photo, name, the VERIFIED mark only when the API says so, subjects, the
 * kinds of lesson with their icons, the starting price with its length and the years of experience, and the rating and "recently booked" only
 * where the API sent them (`RatingSummary`: nothing is drawn otherwise, never a zero). The heart saves the
 * tutor; "Choose tutor" opens the profile (the route holds the tutor id only); "Message tutor" opens the first-message form.
 */
export function TutorCard({ card }: { card: DirectoryCard }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const price = useStartingPriceText()(card);
  const subjects = cardSubjects(card, locale);
  const days = availableDaysSummary(card.availableDays);
  const areas = (card.areas ?? []).map((area) => localName(area.name, locale)).filter(Boolean);
  const tutorId = card.tutorId;
  const name = card.displayName ?? '';
  const open = () => tutorId && router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } });

  return (
    <Card>
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <TutorPhoto mediaId={card.photoMediaId} name={name} />
        <View style={{ flex: 1, gap: spacing[1] }}>
          <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: spacing[2] }}>
            <Text variant="heading" style={{ flex: 1 }}>
              {name}
            </Text>
            <SaveButton tutorId={tutorId} name={name} saved={card.saved} />
          </View>
          {card.verified ? <VerifiedMark /> : null}
          {subjects.map((subject) => (
            <Text key={subject.name} variant="label">
              {[subject.name, subject.from ? (subject.to ? t('tutorDirectory.profile.levelRange', { from: subject.from, to: subject.to }) : subject.from) : null].filter(Boolean).join(' · ')}
            </Text>
          ))}
        </View>
      </View>
      <RatingSummary rating={card.rating} recentlyBooked={card.recentlyBooked} />
      {card.headline ? <Text numberOfLines={3}>{card.headline}</Text> : null}
      <CardKinds services={card.services} />
      {days.days.length > 0 ? <Text variant="caption">{days.all ? t('mobile.tutoring.card.everyDay') : t('mobile.tutoring.card.availableOn', { days: days.days.map((day) => dayShort(day, locale)).join(', ') })}</Text> : null}
      {areas.length > 0 ? <Text variant="caption">{areas.join(' · ')}</Text> : null}
      {(card.languages ?? []).length > 0 ? <Text variant="caption">{(card.languages ?? []).map((code) => languageLabel(code, locale)).join(' · ')}</Text> : null}
      <Text variant="label">{[price, card.yearsExperience !== undefined ? t('tutorDirectory.years', { years: card.yearsExperience }) : null].filter(Boolean).join(' · ')}</Text>
      <Text variant="caption">{t(card.acceptingLearners ? 'tutorDirectory.accepting.yes' : 'tutorDirectory.accepting.no')}</Text>
      <Button label={t('mobile.tutoring.choose')} accessibilityLabel={t('mobile.tutoring.chooseNamed', { name })} disabled={!tutorId} onPress={open} />
      <MessageTutorButton tutorId={tutorId} accepting={card.acceptingLearners} />
    </Card>
  );
}
