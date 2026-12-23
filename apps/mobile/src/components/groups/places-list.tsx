import { useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { gk } from '@/lib/groups/keys';
import { cancelKind, familyReasons, knownPlaceStatus, placeActions, placeParams } from '@/lib/groups/places';
import { cancelPlace } from '@/lib/groups/requests';
import type { GroupPlace } from '@/lib/groups/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure } from '../tutor-directory/states';
import { Button, Text } from '../ui';

import { AreaLine, PlaceChip, usePlaceReasonText } from './home-parts';
import { PlaceReasonSheet } from './place-reason-sheet';
import { useGroupTimes } from './parts';

/**
 * The family's requests and places in classes at a home, listed under their group classes: a row is the class, the tutor, the child's
 * first name, the area, the state and the first class in the person's zone. **Withdraw** (a request) or **End this place** (an accepted
 * one) follows the place's own `capabilities`. The venue is never in a row (it is read on demand, on the place's own screen, **Show the
 * place**, with the screen in front and protected from screenshots). Nothing was paid, so no amount is listed.
 */
export function PlacesRows({ rows, error, hasNextPage, fetching, onMore, onRetry }: { rows: readonly GroupPlace[]; error: unknown; hasNextPage: boolean; fetching: boolean; onMore: () => void; onRetry: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  if (rows.length === 0 && !error) return null;
  return (
    <View accessibilityLabel={t('mobile.groups.home.list.rows')} style={{ gap: spacing[3] }}>
      <Text variant="heading" accessibilityRole="header">
        {t('mobile.groups.home.list.title')}
      </Text>
      {rows.map((place) => (
        <PlaceRow key={place.id} place={place} />
      ))}
      {error ? <Failure error={error} fallback={t('mobile.groups.home.list.loadFailed')} onRetry={onRetry} /> : null}
      {hasNextPage && !error ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={fetching} onPress={onMore} /> : null}
    </View>
  );
}

function PlaceRow({ place }: { place: GroupPlace }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const client = useQueryClient();
  const times = useGroupTimes();
  const reasonText = usePlaceReasonText();
  const [ending, setEnding] = useState(false);
  const status = knownPlaceStatus(place.status);
  const actions = placeActions({ status, capabilities: place.capabilities });
  const kind = cancelKind(status);
  const first = (place.sessions ?? [])[0];
  const learner = place.learner?.firstName ?? '';
  const tutor = place.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
  const statusText = t(`mobile.groups.home.status.${status}`);
  const placeId = place.id;
  const open = () => placeId && router.push({ pathname: '/tutor-directory/group-places/[placeId]', params: placeParams(placeId) });

  return (
    <View style={{ gap: spacing[2] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={[place.classTitle, tutor, learner, first?.startsAt ? times.when(first.startsAt) : '', statusText].filter(Boolean).join(', ')}
        onPress={open}
        style={{ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        <PlaceChip status={status} />
        <Text variant="heading">{place.classTitle ?? ''}</Text>
        <Text>{t('mobile.groups.list.with', { name: tutor })}</Text>
        {learner ? <Text variant="label">{t('mobile.groups.enrolment.for', { name: learner })}</Text> : null}
        <AreaLine area={place.area} />
        {first?.startsAt ? <Text>{t('mobile.groups.home.list.first', { when: times.when(first.startsAt) })}</Text> : null}
      </Pressable>
      {actions.cancel && placeId ? <Button variant="secondary" label={t(kind === 'withdraw' ? 'mobile.groups.home.place.withdraw' : 'mobile.groups.home.place.cancel')} onPress={() => setEnding(true)} /> : null}
      {ending && placeId ? (
        <PlaceReasonSheet
          title={t(kind === 'withdraw' ? 'mobile.groups.home.cancel.withdrawTitle' : 'mobile.groups.home.cancel.title')}
          body={t('mobile.groups.home.cancel.body')}
          confirmLabel={t(kind === 'withdraw' ? 'mobile.groups.home.cancel.withdrawConfirm' : 'mobile.groups.home.cancel.confirm')}
          codes={familyReasons()}
          reasonText={reasonText}
          run={(code) => cancelPlace(placeId, code)}
          onDone={() => {
            void client.invalidateQueries({ queryKey: gk.placesRoot });
            void client.invalidateQueries({ queryKey: gk.place(placeId) });
          }}
          onClose={() => setEnding(false)}
        />
      ) : null}
    </View>
  );
}
