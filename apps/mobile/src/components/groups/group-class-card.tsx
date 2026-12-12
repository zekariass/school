import { router } from 'expo-router';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { isHomeClass } from '@/lib/groups/places';
import { CARD_TIMES, shownPrice, soonestFirst } from '@/lib/groups/rules';
import type { GroupClassCard as Card_ } from '@/lib/groups/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { Button, Card, Text } from '../ui';

import { AreaLine, HomePriceLine } from './home-parts';
import { ClassImage, TutorLine, useAgesText, useGroupTimes } from './parts';

/**
 * One group class of the search: the approved picture (a small rendition), the title, the price of a class, its length, who it is for,
 * the tutor (VERIFIED only when the API says so) and the next weekly times in the person's zone. Only what the API sent: no rating,
 * no total. The title, the times and the button open the class (the route holds the class id only); "Only this tutor's classes"
 * narrows the search to the tutor.
 */
export function GroupClassCard({ card, onOnlyTutor }: { card: Card_; onOnlyTutor?: (tutor: { id: string; name: string }) => void }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const money = useMoney();
  const times = useGroupTimes();
  const agesText = useAgesText();
  const title = card.title ?? '';
  const weekly = soonestFirst(card.weeklyTimes).slice(0, CARD_TIMES);
  const priceMinor = shownPrice(card.weeklyTimes, card.pricePerSessionMinor);
  const home = isHomeClass(card.deliveryMode);
  // A class at a place has no price through the platform: its informative amount is its own line ("paid directly to the tutor").
  const price = !home && priceMinor !== undefined && card.currencyCode ? t('mobile.groups.card.perClass', { amount: money(priceMinor, card.currencyCode) }) : '';
  const open = () => {
    if (card.id) router.push({ pathname: '/tutor-directory/group-class/[classId]', params: { classId: card.id } });
  };
  const tutorId = card.tutor?.id;

  return (
    <Card>
      <ClassImage mediaId={card.imageMediaId} title={title} height={140} />
      <Pressable accessibilityRole="button" accessibilityLabel={t('mobile.groups.card.viewNamed', { title })} onPress={open} style={{ minHeight: minTouchTarget, justifyContent: 'center' }}>
        <Text variant="heading">{title}</Text>
      </Pressable>
      <Text variant="caption">{[price, card.sessionMinutes ? t('mobile.groups.card.minutes', { minutes: card.sessionMinutes }) : '', agesText(card.ageGroups)].filter(Boolean).join(' · ')}</Text>
      {card.subjectName ? <Text variant="caption">{card.subjectName}</Text> : null}
      {home ? (
        <>
          <AreaLine area={card.area} />
          <HomePriceLine priceMinor={priceMinor} currency={card.currencyCode} />
        </>
      ) : null}
      <TutorLine tutor={card.tutor} />
      {onOnlyTutor && tutorId ? <Button variant="ghost" fullWidth={false} label={t('mobile.groups.card.onlyTutor')} onPress={() => onOnlyTutor({ id: tutorId, name: card.tutor?.displayName ?? '' })} /> : null}
      {weekly.length > 0 ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('mobile.groups.card.pickTime')}</Text>
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
            {weekly.map((time) => (
              <Pressable
                key={time.id ?? time.firstSessionAt}
                accessibilityRole="button"
                accessibilityLabel={t('mobile.groups.card.timeLabel', { time: times.short(time) })}
                onPress={open}
                style={{ minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: spacing[3], borderRadius: radii.full, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
                <Text dense variant="label">
                  {times.short(time)}
                </Text>
              </Pressable>
            ))}
          </View>
          <Text variant="caption">{times.yourZone(weekly[0]?.firstSessionAt)}</Text>
        </View>
      ) : null}
      <Button label={t('mobile.groups.card.view')} accessibilityLabel={t('mobile.groups.card.viewNamed', { title })} onPress={open} />
    </Card>
  );
}
