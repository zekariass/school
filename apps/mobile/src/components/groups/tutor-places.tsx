import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { gk } from '@/lib/groups/keys';
import { placeCounts, rosterActions, tutorReasons } from '@/lib/groups/places';
import { acceptPlace, declinePlace, removePlace } from '@/lib/groups/requests';
import type { PlaceReason, RosterPlace } from '@/lib/groups/types';
import { knownAgeBand } from '@/lib/lessons/rules';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Text } from '../ui';

import { PlaceChip, usePlaceReasonText } from './home-parts';
import { PlaceReasonSheet } from './place-reason-sheet';
import { useGroupTimes } from './parts';

type Ending = { kind: 'decline' | 'remove'; entry: RosterPlace } | null;

/**
 * The requests and places of a weekly time of a class at a home, for its tutor. **A row is a first name, an age band and a grade, and the
 * state**: never the adult, a contact, the family's area or an address (a privacy test pins the fields read). A request waits for the
 * tutor's answer (**Accept**: a seat; **Decline**: a reason from the tutor's closed list); an accepted place can be removed with a reason.
 * A request nobody answers ends by itself at the time shown. Buttons follow the entry's status; the API decides again (the time may be
 * full, the learner busy) and its refusals are shown in its own words. Every call is `gcTime: 0`, `networkMode: 'always'`.
 */
export function TutorPlaces({ places, maxLearners }: { places: readonly RosterPlace[]; maxLearners: number | undefined }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const times = useGroupTimes();
  const client = useQueryClient();
  const reasonText = usePlaceReasonText();
  const [ending, setEnding] = useState<Ending>(null);
  const counts = placeCounts(places);
  const refresh = () => void client.invalidateQueries({ queryKey: gk.root });
  const accept = useMutation({ gcTime: 0, networkMode: 'always', mutationFn: (placeId: string) => acceptPlace(placeId), onSuccess: refresh });

  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="heading">{t('mobile.groups.home.tutor.title')}</Text>
      <Text variant="caption">{t('mobile.groups.home.tutor.counts', { waiting: counts.waiting, accepted: counts.accepted, max: maxLearners ?? 0 })}</Text>
      {places.length === 0 ? <Text variant="caption">{t('mobile.groups.home.tutor.empty')}</Text> : null}
      {places.map((entry) => {
        const actions = rosterActions(entry);
        const band = knownAgeBand(entry.ageBand);
        const grade = localName(entry.grade?.name, locale) || entry.gradeLabel || '';
        const detail = [band ? t(`mobile.lessons.tutor.ageBand.${band}`) : '', grade ? t('mobile.tutoring.children.grade', { grade }) : ''].filter(Boolean).join(' · ');
        return (
          <View key={entry.placeId} style={{ gap: spacing[2], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
            <PlaceChip status={entry.status} />
            <Text variant="label">{entry.firstName ?? t('mobile.lessons.tutor.learnerFallback')}</Text>
            {detail ? <Text variant="caption">{detail}</Text> : null}
            {entry.status === 'REQUESTED' && entry.answerBy ? <Text variant="caption">{t('mobile.groups.home.tutor.answerBy', { when: times.when(entry.answerBy) })}</Text> : null}
            {actions.accept ? <Button label={t('mobile.groups.home.tutor.accept')} loading={accept.isPending} disabled={accept.isPending} onPress={() => entry.placeId && accept.mutate(entry.placeId)} /> : null}
            {actions.decline ? <Button variant="secondary" label={t('mobile.groups.home.tutor.decline')} onPress={() => setEnding({ kind: 'decline', entry })} /> : null}
            {actions.remove ? <Button variant="secondary" label={t('mobile.groups.home.tutor.remove')} onPress={() => setEnding({ kind: 'remove', entry })} /> : null}
          </View>
        );
      })}
      {accept.isError ? <ProblemBanner error={accept.error} fallbackTitle={t('mobile.groups.home.tutor.acceptFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      {ending?.entry.placeId ? (
        <PlaceReasonSheet
          title={t(`mobile.groups.home.tutor.${ending.kind}Dialog.title`)}
          body={t(`mobile.groups.home.tutor.${ending.kind}Dialog.body`)}
          confirmLabel={t(`mobile.groups.home.tutor.${ending.kind}Dialog.confirm`)}
          codes={tutorReasons()}
          reasonText={reasonText}
          run={(code: PlaceReason) => (ending.kind === 'decline' ? declinePlace(ending.entry.placeId!, code) : removePlace(ending.entry.placeId!, code))}
          onDone={refresh}
          onClose={() => setEnding(null)}
        />
      ) : null}
    </View>
  );
}
