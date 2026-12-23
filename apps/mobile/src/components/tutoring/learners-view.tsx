import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { learnersKey } from '@/lib/tutoring/keys';
import { LEARNERS_MAX, mayAddLearner, mayChangeLearner, mayDeleteLearner, splitLearners } from '@/lib/tutoring/learners';
import { useLearners } from '@/lib/tutoring/queries';
import { deleteLearner } from '@/lib/tutoring/requests';
import type { Learner } from '@/lib/tutoring/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, Card, EmptyState, SectionLabel, Text } from '../ui';

import { LearnerSheet } from './learner-sheet';

/**
 * "My children": the learners of this adult. The ones linked through a school are read only ("from your school": the school's own
 * records, never copied), the ones the adult added can be edited and removed (the API refuses a removal while a lesson is ahead
 * and says so). Only the API's answer is shown: a first name, an age and a grade, nothing else about a child.
 */
export function LearnersView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const learners = useLearners();
  const [editing, setEditing] = useState<Learner | 'new' | null>(null);
  const retry = () => void learners.refetch();

  if (learners.isError) return <Failure error={learners.error} fallback={t('mobile.tutoring.children.loadFailed')} onRetry={retry} />;
  if (!learners.data) return learners.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;

  const list = learners.data.items ?? [];
  const groups = splitLearners(list);
  return (
    <View style={{ gap: spacing[4] }}>
      {list.length === 0 ? <EmptyState icon={{ ios: 'figure.and.child.holdinghands', android: 'family_restroom' }} title={t('mobile.tutoring.children.emptyTitle')} body={t('mobile.tutoring.children.emptyBody')} /> : null}
      <Section title={t('mobile.tutoring.children.you')} learners={groups.self} onEdit={setEditing} />
      <Section title={t('mobile.tutoring.children.fromSchool')} hint={t('mobile.tutoring.children.fromSchoolHint')} learners={groups.linked} onEdit={setEditing} />
      <Section title={t('mobile.tutoring.children.added')} learners={groups.own} onEdit={setEditing} />
      {mayAddLearner(list) ? (
        <Button label={t('mobile.tutoring.children.add')} onPress={() => setEditing('new')} />
      ) : (
        <Text variant="caption">{t('mobile.tutoring.children.limit', { max: LEARNERS_MAX })}</Text>
      )}
      {editing ? <LearnerSheet key={editing === 'new' ? 'new' : editing.id} learner={editing === 'new' ? null : editing} onClose={() => setEditing(null)} /> : null}
    </View>
  );
}

function Section({ title, hint, learners, onEdit }: { title: string; hint?: string; learners: readonly Learner[]; onEdit: (learner: Learner) => void }) {
  const { spacing } = useAppTheme();
  if (learners.length === 0) return null;
  return (
    <View style={{ gap: spacing[2] }}>
      <SectionLabel label={title} />
      {hint ? <Text variant="callout" tone="muted">{hint}</Text> : null}
      {learners.map((learner) => (
        <LearnerCard key={learner.id} learner={learner} onEdit={() => onEdit(learner)} />
      ))}
    </View>
  );
}

function LearnerCard({ learner, onEdit }: { learner: Learner; onEdit: () => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const client = useQueryClient();
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteLearner(learner.id!),
    onSuccess: () => void client.invalidateQueries({ queryKey: learnersKey }),
  });
  const grade = localName(learner.grade?.name, locale) || learner.gradeLabel || '';
  const name = learner.firstName ?? t('mobile.tutoring.children.you');

  function confirmRemove() {
    Alert.alert(t('mobile.tutoring.children.removeTitle'), t('mobile.tutoring.children.removeBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.tutoring.children.remove'), style: 'destructive', onPress: () => remove.mutate() },
    ]);
  }

  return (
    <Card>
      <Text variant="heading">{name}</Text>
      <Text variant="caption">{[learner.ageYears !== undefined ? t('mobile.tutoring.children.age', { age: learner.ageYears }) : null, grade ? t('mobile.tutoring.children.grade', { grade }) : null].filter(Boolean).join(' · ')}</Text>
      {remove.isError ? <ProblemBanner error={remove.error} fallbackTitle={t('mobile.tutoring.children.removeFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      {mayChangeLearner(learner) ? <Button variant="secondary" label={t('common.edit')} accessibilityLabel={t('mobile.tutoring.children.editNamed', { name })} onPress={onEdit} /> : null}
      {mayDeleteLearner(learner) ? <Button variant="destructive" label={t('mobile.tutoring.children.remove')} accessibilityLabel={t('mobile.tutoring.children.removeNamed', { name })} loading={remove.isPending} onPress={confirmRemove} /> : null}
    </Card>
  );
}
