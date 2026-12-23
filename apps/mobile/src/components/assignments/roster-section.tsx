import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { extensionOf } from '@/lib/assignments/deadline';
import { rosterRows, type RosterRow } from '@/lib/assignments/groups';
import { hasWork, needsConnection, rosterActions, rosterState, summarizeRoster } from '@/lib/assignments/model';
import { refreshAssignments, useExtensions, useRoster } from '@/lib/assignments/queries';
import { markStudent, unmarkStudent } from '@/lib/assignments/requests';
import type { Assignment, MarkStatus, RosterEntry } from '@/lib/assignments/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, SectionLabel, Text } from '../ui';

import { AttemptsSection } from './attempts-section';
import { ExtensionSheet } from './extension-sheet';
import { ReviewSheet } from './review-sheet';
import { StateBadge } from './state-badge';

/**
 * A reviewing teacher's roster: every addressed student with the latest handed-in attempt (a draft is invisible), four numbers on
 * top, and per row the actions the attempt's own flags allow. A student's work opens only when asked (it is children's work).
 * Marking a student missing or excused, and taking a mark back, are confirmed; the API refuses what is not allowed.
 */
export function RosterSection({ assignment }: { assignment: Assignment }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const { query, entries } = useRoster(assignment.schoolId, assignment.id, assignment.capabilities.canReview === true);
  const [reviewing, setReviewing] = useState<RosterRow | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [problem, setProblem] = useState<unknown>(null);
  const groupWork = !!assignment.groupWork;
  const rows = rosterRows(entries, groupWork);
  const summary = summarizeRoster(rows.map((row) => row.entry));
  const zone = usePlaceOfSchool(assignment.schoolId)?.timeZone;
  const formatInstant = useFormatInstant(zone);
  // An extension needs the assignment's own date and the right to change it (`canEdit` is false once archived).
  const canExtend = !!assignment.capabilities.canEdit && !!assignment.dueAt && !!zone;
  const extensions = useExtensions(assignment.schoolId, assignment.id, canExtend);
  const [extending, setExtending] = useState<RosterRow | null>(null);

  async function run(studentId: string, call: () => Promise<unknown>) {
    if (busy) return;
    setBusy(studentId);
    setProblem(null);
    try {
      await call();
      await refreshAssignments(queryClient);
    } catch (error) {
      setProblem(error);
    } finally {
      setBusy(null);
    }
  }

  function mark(entry: RosterEntry, status: MarkStatus) {
    const name = entry.displayName ?? '';
    Alert.alert(t(status === 'MISSING' ? 'mobile.assignments.roster.missingTitle' : 'mobile.assignments.roster.excuseTitle', { name }), t('mobile.assignments.roster.markBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t(status === 'MISSING' ? 'mobile.assignments.roster.markMissing' : 'mobile.assignments.roster.markExcused'), onPress: () => void run(entry.studentId, () => markStudent(assignment.schoolId, assignment.id, entry.studentId, status)) },
    ]);
  }

  function unmark(entry: RosterEntry) {
    Alert.alert(t('mobile.assignments.roster.takeBackTitle', { name: entry.displayName ?? '' }), t('mobile.assignments.roster.takeBackBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.assignments.roster.takeBack'), onPress: () => void run(entry.studentId, () => unmarkStudent(assignment.schoolId, assignment.id, entry.studentId)) },
    ]);
  }

  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={t('mobile.assignments.roster.title')} />
      {query.isPending ? (
        <ActivityIndicator />
      ) : query.isError && entries.length === 0 ? (
        <ProblemBanner error={query.error} fallbackTitle={t('mobile.assignments.loadFailedTitle')} fallbackBody={t('mobile.assignments.loadFailedBody')} onRetry={() => void query.refetch()} />
      ) : (
        <>
          <Text accessibilityLiveRegion="polite">
            {t('mobile.assignments.roster.summary', { handedIn: summary.handedIn, total: summary.total, toReview: summary.toReview })}
          </Text>
          {entries.length === 0 ? <Text variant="caption">{t('mobile.assignments.roster.empty')}</Text> : null}
          {rows.map((row) => {
            const { entry, target } = row;
            const actions = rosterActions(entry, groupWork);
            const name = row.name || t('mobile.assignments.roster.unnamed');
            const attempts = entry.latest ? [entry.latest] : [];
            const extension = target ? extensionOf(extensions.data, target) : undefined;
            return (
              <Card key={row.key}>
                <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[2] }}>
                  <Text variant="label" style={{ flex: 1 }}>
                    {name}
                  </Text>
                  <StateBadge state={rosterState(entry)} />
                </View>
                {row.members.length > 0 ? <Text variant="caption">{row.members.join(', ')}</Text> : null}
                {groupWork && !entry.groupId ? <Text variant="caption">{t('mobile.assignments.team.none')}</Text> : null}
                {extension ? <Text variant="caption">{t('mobile.assignments.extension.until', { when: formatInstant(extension.dueAt) })}</Text> : null}
                {entry.attempts && entry.attempts > 1 ? <Text variant="caption">{t('mobile.assignments.roster.attemptsMade', { n: entry.attempts })}</Text> : null}
                <View style={{ gap: spacing[2] }}>
                  {hasWork(entry) ? (
                    <Button variant="ghost" label={open === entry.studentId ? t('mobile.assignments.roster.hideWork') : t('mobile.assignments.roster.showWork')} onPress={() => setOpen(open === entry.studentId ? null : entry.studentId)} />
                  ) : null}
                  {actions.review ? <Button label={t('mobile.assignments.roster.review')} onPress={() => setReviewing(row)} /> : null}
                  {canExtend && target && extensions.isSuccess ? (
                    <Button variant="ghost" label={extension ? t('mobile.assignments.extension.change') : t('mobile.assignments.extension.give')} onPress={() => setExtending(row)} />
                  ) : null}
                  {actions.mark ? (
                    <View style={{ flexDirection: 'row', gap: spacing[2] }}>
                      <View style={{ flex: 1 }}>
                        <Button variant="ghost" label={t('mobile.assignments.roster.markExcused')} loading={busy === entry.studentId} onPress={() => mark(entry, 'EXCUSED')} />
                      </View>
                      <View style={{ flex: 1 }}>
                        <Button variant="destructive" label={t('mobile.assignments.roster.markMissing')} loading={busy === entry.studentId} onPress={() => mark(entry, 'MISSING')} />
                      </View>
                    </View>
                  ) : null}
                  {actions.unmark ? <Button variant="ghost" label={t('mobile.assignments.roster.takeBack')} loading={busy === entry.studentId} onPress={() => unmark(entry)} /> : null}
                </View>
                {open === entry.studentId ? <AttemptsSection attempts={attempts} schoolId={assignment.schoolId} title={name} /> : null}
              </Card>
            );
          })}
          {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.assignments.roster.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
          {problem ? (
            needsConnection(problem) ? (
              <Text tone="destructive" accessibilityLiveRegion="polite">
                {t('mobile.assignments.review.offline')}
              </Text>
            ) : (
              <Text tone="destructive" accessibilityLiveRegion="polite">
                {problemOf(problem)?.detail ?? t('mobile.assignments.review.failed')}
              </Text>
            )
          ) : null}
        </>
      )}
      <ReviewSheet attempt={reviewing?.entry.latest ?? null} studentName={reviewing?.name || t('mobile.assignments.roster.unnamed')} schoolId={assignment.schoolId} onClose={() => setReviewing(null)} />
      {extending?.target && zone ? (
        <ExtensionSheet
          assignment={assignment}
          zone={zone}
          name={extending.name || t('mobile.assignments.roster.unnamed')}
          target={extending.target}
          existing={extensionOf(extensions.data, extending.target)}
          onClose={() => setExtending(null)}
        />
      ) : null}
    </View>
  );
}
