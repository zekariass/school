import { useMutation, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Alert, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { gk } from '@/lib/groups/keys';
import { useMyClasses } from '@/lib/groups/queries';
import { archiveClass, submitClass } from '@/lib/groups/requests';
import { isHomeClass } from '@/lib/groups/places';
import { classActions, isGroupsDisabled, knownReviewReason, knownSectionStatus, sectionTone } from '@/lib/groups/rules';
import type { ClassMine, SectionSummary } from '@/lib/groups/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, Card, EmptyState, Text } from '../ui';

import { ClassSheet } from './class-sheet';
import { AreaLine, HomeNote, HomePriceLine } from './home-parts';
import { ClassImage, Pill, useAgesText } from './parts';
import { SectionSheet } from './section-sheets';

const ICON = { ios: 'person.3.fill', android: 'groups' } as const;

/**
 * The tutor's group classes: a card per class (picture, title, state, subject, who it is for, learners, price, a note while its words
 * wait for review) with its weekly times (each opens its page), Edit, Send for review, Add a weekly time and Archive. The tab exists only
 * once the API lets the tutor read their classes (403 `tutoring.group_classes_disabled` keeps it away). Every action follows the class's
 * status; the API decides again.
 */
export function TutorGroupsView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const classes = useMyClasses();
  const [editing, setEditing] = useState<ClassMine | 'new' | null>(null);
  const retry = () => void classes.refetch();

  if (classes.isError && isGroupsDisabled(classes.error)) return <EmptyState icon={ICON} title={t('mobile.groups.list.offTitle')} body={t('mobile.groups.list.off')} />;
  if (classes.isError && !classes.data) return <Failure error={classes.error} fallback={t('mobile.groups.tutor.loadFailed')} onRetry={retry} />;
  if (!classes.data) return classes.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;

  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="caption">{t('mobile.groups.tutor.hint')}</Text>
      <Button label={t('mobile.groups.tutor.newClass')} onPress={() => setEditing('new')} />
      {classes.data.length === 0 ? <EmptyState icon={ICON} title={t('mobile.groups.tutor.emptyTitle')} body={t('mobile.groups.tutor.empty')} /> : null}
      {classes.data.map((group) => (
        <ClassCard key={group.id} group={group} onEdit={() => setEditing(group)} />
      ))}
      {editing ? <ClassSheet key={editing === 'new' ? 'new' : editing.id} mine={editing === 'new' ? null : editing} onClose={() => setEditing(null)} /> : null}
    </View>
  );
}

function ClassCard({ group, onEdit }: { group: ClassMine; onEdit: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const money = useMoney();
  const agesText = useAgesText();
  const [adding, setAdding] = useState(false);
  const actions = classActions(group.status);
  const refresh = () => void client.invalidateQueries({ queryKey: gk.mine });
  const submit = useMutation({ gcTime: 0, networkMode: 'always', mutationFn: () => submitClass(group.id!), onSuccess: refresh });
  const archive = useMutation({ gcTime: 0, networkMode: 'always', mutationFn: () => archiveClass(group.id!), onSuccess: refresh });
  const title = group.title ?? '';

  function confirmArchive() {
    Alert.alert(t('mobile.groups.tutor.archiveDialog.title'), t('mobile.groups.tutor.archiveDialog.body'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.groups.tutor.archiveDialog.confirm'), style: 'destructive', onPress: () => archive.mutate() },
    ]);
  }

  return (
    <Card>
      <ClassImage mediaId={group.imageMediaId} title={title} height={120} />
      <Pill label={t(`mobile.groups.status.class.${group.status ?? 'DRAFT'}`)} tone={group.status === 'PUBLISHED' ? 'good' : 'neutral'} />
      <Text variant="heading">{title}</Text>
      <Text variant="caption">
        {[group.subjectName, agesText(group.ageGroups), group.minLearners !== undefined && group.maxLearners !== undefined ? t('mobile.groups.tutor.learners', { min: group.minLearners, max: group.maxLearners }) : '', group.sessionMinutes ? t('mobile.groups.card.minutes', { minutes: group.sessionMinutes }) : '']
          .filter(Boolean)
          .join(' · ')}
      </Text>
      {isHomeClass(group.deliveryMode) ? (
        <>
          <AreaLine area={group.area} />
          <HomePriceLine priceMinor={group.pricePerSessionMinor} currency={group.currencyCode} />
          <HomeNote />
        </>
      ) : null}
      {!isHomeClass(group.deliveryMode) && group.pricePerSessionMinor !== undefined && group.currencyCode ? <Text variant="label">{t('mobile.groups.card.perClass', { amount: money(group.pricePerSessionMinor, group.currencyCode) })}</Text> : null}
      {group.status === 'PENDING_REVIEW' ? <Text variant="caption">{[t('mobile.groups.tutor.inReview'), group.everApproved ? t('mobile.groups.tutor.inReviewRunning') : ''].filter(Boolean).join(' ')}</Text> : null}
      {group.status === 'DRAFT' && group.reasonCode ? <Text variant="label">{t('mobile.groups.tutor.returned', { reason: t(`mobile.groups.tutor.reason.${knownReviewReason(group.reasonCode)}`) })}</Text> : null}

      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.groups.tutor.times')}</Text>
        {(group.sections ?? []).length === 0 ? <Text variant="caption">{t('mobile.groups.tutor.noTimes')}</Text> : null}
        {(group.sections ?? []).map((section) => (
          <SectionLine key={section.id} section={section} home={isHomeClass(group.deliveryMode)} />
        ))}
      </View>

      {submit.isError ? <ProblemBanner error={submit.error} fallbackTitle={t('mobile.groups.tutor.submitFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      {archive.isError ? <ProblemBanner error={archive.error} fallbackTitle={t('mobile.groups.tutor.archiveDialog.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      {actions.edit ? <Button variant="secondary" label={t('mobile.groups.tutor.edit')} onPress={onEdit} /> : null}
      {actions.submit ? <Button label={t('mobile.groups.tutor.submit')} loading={submit.isPending} onPress={() => submit.mutate()} /> : null}
      {actions.addSection ? <Button variant="secondary" label={t('mobile.groups.tutor.addTime')} onPress={() => setAdding(true)} /> : null}
      {actions.archive ? <Button variant="destructive" label={t('mobile.groups.tutor.archive')} loading={archive.isPending} onPress={confirmArchive} /> : null}
      {adding && group.id ? <SectionSheet classId={group.id} section={null} onClose={() => setAdding(false)} onSaved={(id) => id && router.push({ pathname: '/tutor-services/group-sections/[sectionId]', params: { sectionId: id } })} /> : null}
    </Card>
  );
}

/** One weekly time of a class: the date of its first class and its clock (the time's own zone, which is the tutor's), state, classes and places; it opens the time's page. */
function SectionLine({ section, home }: { section: SectionSummary; home: boolean }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const formatDate = useFormatCivilDate();
  const status = knownSectionStatus(section.status);
  const open = () => section.id && router.push({ pathname: '/tutor-services/group-sections/[sectionId]', params: { sectionId: section.id } });
  const rhythm = section.firstSessionOn ? t('mobile.groups.tutor.sectionLine', { date: formatDate(section.firstSessionOn), time: (section.startTime ?? '').slice(0, 5) }) : '';
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[rhythm, t(`mobile.groups.status.section.${status}`)].filter(Boolean).join(', ')}
      onPress={open}
      style={{ minHeight: minTouchTarget, gap: spacing[1], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <Pill label={t(`mobile.groups.status.section.${status}`)} tone={sectionTone(status)} />
      {rhythm ? <Text variant="label">{rhythm}</Text> : null}
      <Text variant="caption">{home ? t('mobile.groups.home.tutor.sessionsAndSeats', { sessions: section.sessionCount ?? 0, taken: section.seatsTaken ?? 0 }) : t('mobile.groups.tutor.sessionsAndPlaces', { sessions: section.sessionCount ?? 0, taken: section.seatsTaken ?? 0, paid: section.confirmed ?? 0 })}</Text>
    </Pressable>
  );
}
