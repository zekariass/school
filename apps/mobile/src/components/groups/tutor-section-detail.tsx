import { useMutation, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { gk } from '@/lib/groups/keys';
import { useMySection } from '@/lib/groups/queries';
import { canPublishHome, isHomeClass, venueEditable } from '@/lib/groups/places';
import { publishSection } from '@/lib/groups/requests';
import { attended, groupRoomParams, isGone, knownSectionStatus, knownSessionStatus, mayStart, rosterCounts, sectionActions, sectionTone, sessionTone } from '@/lib/groups/rules';
import type { RosterEntry, SectionMine, SessionMine } from '@/lib/groups/types';
import { knownAgeBand } from '@/lib/lessons/rules';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { HomeNote, HomePriceLine } from './home-parts';
import { Pill, useGroupTimes } from './parts';
import { CancelSectionSheet, MoveDeadlineSheet, SectionSheet } from './section-sheets';
import { TutorPlaces } from './tutor-places';
import { VenueCard } from './venue-card';

/**
 * The tutor's page of one weekly time: its rhythm and money (the API's figures), the places and the minimum, the enrolment deadline, the
 * classes with how many learners attended and **Start the class** as the host (from the class's own `canJoin`), and the **roster**: a row
 * per learner with **first name, age band and grade only** and the state of the place; never a family, a payment, a contact or a
 * surname. Publish, edit (a draft only), move the deadline (once) and cancel follow the API's flags.
 */
export function TutorSectionDetail({ sectionId }: { sectionId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const section = useMySection(sectionId);
  const retry = () => void section.refetch();
  if (section.isError && isGone(section.error)) return <NothingHere />;
  if (section.isError && !section.data) return <Failure error={section.error} fallback={t('mobile.groups.tutor.section.loadFailed')} onRetry={retry} />;
  if (!section.data) return section.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return <Body section={section.data} />;
}

function Body({ section }: { section: SectionMine }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const money = useMoney();
  const times = useGroupTimes();
  const formatDate = useFormatCivilDate();
  const [sheet, setSheet] = useState<'edit' | 'deadline' | 'cancel' | null>(null);
  const status = knownSectionStatus(section.status);
  const actions = sectionActions(section);
  const counts = rosterCounts(section.roster);
  const publish = useMutation({
    gcTime: 0,
    networkMode: 'always',
    mutationFn: () => publishSection(section.id!),
    onSuccess: (saved) => {
      client.setQueryData(gk.mySection(section.id!), saved);
      void client.invalidateQueries({ queryKey: gk.mine });
    },
  });
  const currency = section.currencyCode;
  // M47d: a weekly time of a class at a home has no money, no classroom and no paid roster: places, and the venue the tutor gives before publishing.
  const home = isHomeClass(section.deliveryMode);
  const needsVenue = home && actions.publish && !canPublishHome(section);

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Pill label={t(`mobile.groups.status.section.${status}`)} tone={sectionTone(status)} />
        {section.firstSessionOn ? <Text variant="heading">{t('mobile.groups.tutor.sectionLine', { date: formatDate(section.firstSessionOn), time: (section.startTime ?? '').slice(0, 5) })}</Text> : null}
        {section.timeZone ? <Text variant="caption">{t('mobile.groups.tutor.section.zone', { zone: section.timeZone.replace(/_/g, ' ') })}</Text> : null}
        <Text>{t('mobile.groups.tutor.section.classes', { count: section.sessionCount ?? 0 })}</Text>
        {home ? <HomePriceLine priceMinor={section.pricePerSessionMinor} currency={currency} /> : null}
        {!home && section.pricePerSessionMinor !== undefined && currency ? <Text variant="label">{t('mobile.groups.card.perClass', { amount: money(section.pricePerSessionMinor, currency) })}</Text> : null}
        {!home && section.totalMinor !== undefined && currency ? <Text variant="caption">{t('mobile.groups.tutor.section.total', { amount: money(section.totalMinor, currency) })}</Text> : null}
        {home ? (
          <Text variant="label">{t('mobile.groups.home.tutor.seats', { taken: section.seatsTaken ?? 0, max: section.maxLearners ?? 0 })}</Text>
        ) : (
          <Text variant="label">{t('mobile.groups.tutor.section.places', { taken: section.seatsTaken ?? 0, max: section.maxLearners ?? 0, paid: section.confirmed ?? 0 })}</Text>
        )}
        {section.minLearners !== undefined ? <Text variant="caption">{t('mobile.groups.tutor.section.minimum', { count: section.minLearners })}</Text> : null}
        {section.enrolmentDeadline ? <Text variant="caption">{t('mobile.groups.tutor.section.deadline', { when: times.when(section.enrolmentDeadline) })}</Text> : null}
      </Card>

      {publish.isError ? <ProblemBanner error={publish.error} fallbackTitle={t('mobile.groups.tutor.section.publishFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      {home ? <HomeNote /> : null}
      {home && section.id ? <VenueCard sectionId={section.id} given={section.venueGiven === true} editable={venueEditable(status)} /> : null}
      {needsVenue ? <Text variant="caption">{t('mobile.groups.home.tutor.venueFirst')}</Text> : null}
      {actions.publish ? <Button label={t('mobile.groups.tutor.section.publish')} loading={publish.isPending} disabled={needsVenue} onPress={() => publish.mutate()} /> : null}
      {actions.publish ? <Button variant="secondary" label={t('mobile.groups.tutor.edit')} onPress={() => setSheet('edit')} /> : null}
      {actions.moveDeadline ? <Button variant="secondary" label={t('mobile.groups.tutor.section.moveDeadline')} onPress={() => setSheet('deadline')} /> : null}

      <View style={{ gap: spacing[2] }}>
        <Text variant="heading">{t('mobile.groups.tutor.section.sessions')}</Text>
        {(section.sessions ?? []).length === 0 ? <Text variant="caption">{t('mobile.groups.tutor.section.noSessions')}</Text> : null}
        {(section.sessions ?? []).map((session) => (
          <SessionLine key={session.id ?? session.seq} session={session} home={home} />
        ))}
      </View>

      {home ? (
        <TutorPlaces places={section.places ?? []} maxLearners={section.maxLearners} />
      ) : (
        <View style={{ gap: spacing[2] }}>
          <Text variant="heading">{t('mobile.groups.tutor.section.roster')}</Text>
          <Text variant="caption">{t('mobile.groups.tutor.section.rosterCounts', { paid: counts.paid, held: counts.held })}</Text>
          {(section.roster ?? []).length === 0 ? <Text variant="caption">{t('mobile.groups.tutor.section.noRoster')}</Text> : null}
          {(section.roster ?? []).map((entry) => (
            <RosterRow key={entry.enrolmentId} entry={entry} sessions={section.sessions ?? []} />
          ))}
        </View>
      )}

      {actions.cancel ? <Button variant="destructive" label={t('mobile.groups.tutor.section.cancel')} onPress={() => setSheet('cancel')} /> : null}

      {sheet === 'edit' && section.classId ? <SectionSheet classId={section.classId} section={section} onClose={() => setSheet(null)} /> : null}
      {sheet === 'deadline' ? <MoveDeadlineSheet section={section} onClose={() => setSheet(null)} /> : null}
      {sheet === 'cancel' ? <CancelSectionSheet section={section} onClose={() => setSheet(null)} /> : null}
    </View>
  );
}

function SessionLine({ session, home }: { session: SessionMine; home: boolean }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const times = useGroupTimes();
  const status = knownSessionStatus(session.status);
  const id = session.id;
  return (
    <View style={{ gap: spacing[2], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <Text variant="label">{t('mobile.groups.enrolment.sessionNumber', { number: session.seq ?? 0 })}</Text>
      <Text>{times.when(session.startsAt)}</Text>
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
        <Pill label={t(`mobile.groups.status.session.${status}`)} tone={sessionTone(status)} />
        {session.learnersAttended !== undefined && status !== 'SCHEDULED' ? <Pill label={t('mobile.groups.tutor.section.attended', { count: session.learnersAttended })} tone="neutral" /> : null}
      </View>
      {!home && mayStart(session) && id ? <Button label={t('mobile.groups.tutor.section.start')} onPress={() => router.push({ pathname: '/tutor-classroom/group/[sessionId]', params: groupRoomParams(id, 'tutor') })} /> : null}
    </View>
  );
}

/** A learner as the tutor sees them: first name, age band and grade, the state of the place and the classes the learner's seat attended. Nothing else is in the answer, and nothing else is drawn. */
function RosterRow({ entry, sessions }: { entry: RosterEntry; sessions: readonly SessionMine[] }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const band = knownAgeBand(entry.ageBand);
  const grade = localName(entry.grade?.name, locale) || entry.gradeLabel || '';
  const detail = [band ? t(`mobile.lessons.tutor.ageBand.${band}`) : '', grade ? t('mobile.tutoring.children.grade', { grade }) : ''].filter(Boolean).join(' · ');
  const state = t(`mobile.groups.status.roster.${entry.status ?? 'HELD'}`);
  const marks = sessions.filter((session) => attended(entry, session.seq)).map((session) => session.seq);
  return (
    <View accessible accessibilityLabel={[entry.firstName, detail, state].filter(Boolean).join(', ')} style={{ gap: spacing[1], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <Text variant="label">{entry.firstName ?? t('mobile.lessons.tutor.learnerFallback')}</Text>
      {detail ? <Text variant="caption">{detail}</Text> : null}
      <Text variant="caption">{state}</Text>
      {marks.length > 0 ? <Text variant="caption">{t('mobile.groups.tutor.section.attendedClasses', { classes: marks.join(', ') })}</Text> : null}
    </View>
  );
}
