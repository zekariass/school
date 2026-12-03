import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { assessmentResultsKey } from '@/lib/grading/keys';
import { ENTRY_PROBLEM_LABEL, MARK_KIND_LABEL, rejectionLabel } from '@/lib/grading/labels';
import {
  FEEDBACK_LIMIT,
  MARK_KINDS,
  answerFor,
  applyWritten,
  buildEntry,
  draftOf,
  isDirty,
  type MarkDraft,
  type MarkKind,
  type RubricState,
} from '@/lib/grading/marks';
import { refreshGrading, useRubric } from '@/lib/grading/queries';
import { writeResults } from '@/lib/grading/requests';
import { needsConnection } from '@/lib/grading/state';
import type { Assessment, AssessmentResults, GradingResult, GradingStudent } from '@/lib/grading/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Chips } from '../feed/chips';
import { Button, Card, Sheet, Text, TextField } from '../ui';

import { useMarkText } from './mark-text';

export interface MarkSheetProps {
  schoolId: string;
  assessment: Assessment;
  /** The student being marked, with the result as it was when the sheet opened; null closes the sheet. */
  target: { student: GradingStudent; result: GradingResult | undefined } | null;
  onClose: () => void;
  /** Opens the next student of the roster, when there is one. */
  onNext: (() => void) | null;
}

/**
 * Enters or corrects one student's mark. What is typed stays in this sheet's state until it is sent or the sheet closes (and
 * closing with changes asks first). The write carries the version the sheet saw, so a mark somebody else changed meanwhile is
 * never overwritten silently: the teacher keeps theirs or uses their own. Saving needs a connection: nothing is queued.
 */
export function MarkSheet({ schoolId, assessment, target, onClose, onNext }: MarkSheetProps) {
  const t = useTranslations();
  const [dirty, setDirty] = useState(false);

  function close() {
    if (!dirty) {
      onClose();
      return;
    }
    Alert.alert(t('mobile.grading.teacher.discardTitle'), t('mobile.grading.teacher.discardBody'), [
      { text: t('mobile.grading.teacher.keepEditing'), style: 'cancel' },
      {
        text: t('mobile.grading.teacher.discard'),
        style: 'destructive',
        onPress: () => {
          setDirty(false);
          onClose();
        },
      },
    ]);
  }

  return (
    <Sheet visible={!!target} onClose={close} avoidKeyboard>
      {target ? (
        <MarkBody
          key={target.student.studentId}
          schoolId={schoolId}
          assessment={assessment}
          student={target.student}
          result={target.result}
          onDirty={setDirty}
          onClose={close}
          onDone={() => {
            setDirty(false);
            onClose();
          }}
          onNext={
            onNext
              ? () => {
                  setDirty(false);
                  onNext();
                }
              : null
          }
        />
      ) : null}
    </Sheet>
  );
}

function MarkBody({
  schoolId,
  assessment,
  student,
  result,
  onDirty,
  onClose,
  onDone,
  onNext,
}: {
  schoolId: string;
  assessment: Assessment;
  student: GradingStudent;
  result: GradingResult | undefined;
  onDirty: (dirty: boolean) => void;
  onClose: () => void;
  onDone: () => void;
  onNext: (() => void) | null;
}) {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const queryClient = useQueryClient();
  const markText = useMarkText(assessment.maxScore);
  // What the sheet opened with: a refetch behind it never moves the version the teacher's edits are made against.
  const [opened] = useState<MarkDraft>(() => draftOf(result));
  const [current] = useState(result);
  const [draft, setDraft] = useState(opened);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [conflict, setConflict] = useState<{ theirs: GradingResult | undefined } | null>(null);
  const rubricQuery = useRubric(schoolId, assessment.rubricId);
  useAnnounce(error);

  const rubric: RubricState = !assessment.rubricId
    ? { kind: 'none' }
    : rubricQuery.data
      ? { kind: 'criteria', ids: rubricQuery.data.criteria.map((criterion) => criterion.id) }
      : { kind: 'unavailable' };
  const rubricLoading = !!assessment.rubricId && rubricQuery.isPending;

  function change(next: Partial<MarkDraft>) {
    const updated = { ...draft, ...next };
    setDraft(updated);
    setError(null);
    onDirty(isDirty(opened, updated));
  }

  async function save(over: GradingResult | undefined, then: () => void) {
    if (busy) return;
    const built = buildEntry(student.studentId, draft, opened, over, rubric);
    if (!built.ok) {
      setError(t(ENTRY_PROBLEM_LABEL[built.problem], { max: String(FEEDBACK_LIMIT) }));
      return;
    }
    setBusy(true);
    setError(null);
    setConflict(null);
    try {
      const written = await writeResults(schoolId, assessment.classId, assessment.id, [built.entry]);
      queryClient.setQueryData<AssessmentResults>(assessmentResultsKey(schoolId, assessment.classId, assessment.id), (data) => (data ? applyWritten(data, written) : data));
      const answer = answerFor(written, student.studentId);
      if (answer.kind === 'saved') {
        then();
        // Counts and statuses on the lists are the server's: ask again.
        void refreshGrading(queryClient);
      } else if (answer.kind === 'conflict') {
        setConflict({ theirs: answer.theirs });
      } else {
        setError(t(rejectionLabel(answer.code)));
      }
    } catch (failure) {
      setError(needsConnection(failure) ? t('mobile.grading.teacher.offlineSave') : (problemOf(failure)?.detail ?? t('school.grading.dialog.failed')));
      if (!needsConnection(failure)) void refreshGrading(queryClient);
    } finally {
      setBusy(false);
    }
  }

  const mine = draft.kind === 'marked' && !assessment.rubricId && draft.score.trim() ? draft.score.trim() : t(MARK_KIND_LABEL[draft.kind]);

  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="heading">{t('school.grading.mark.title', { name: student.displayName })}</Text>
      <Text variant="caption">{assessment.title}</Text>
      <Chips<MarkKind>
        accessibilityLabel={t('school.grading.mark.status')}
        value={draft.kind}
        onChange={(kind) => change({ kind })}
        chips={MARK_KINDS.map((kind) => ({ value: kind, label: t(MARK_KIND_LABEL[kind]) }))}
      />
      {draft.kind !== 'marked' ? null : !assessment.rubricId ? (
        <TextField
          label={t('school.grading.mark.score')}
          hint={assessment.maxScore === undefined ? undefined : t('school.grading.mark.scoreHint', { max: String(assessment.maxScore) })}
          value={draft.score}
          onChangeText={(score) => change({ score })}
          keyboardType="decimal-pad"
          autoComplete="off"
        />
      ) : rubricLoading ? (
        <ActivityIndicator color={colors.primary} />
      ) : !rubricQuery.data ? (
        <Text>{t('school.grading.mark.rubricMissing')}</Text>
      ) : (
        rubricQuery.data.criteria.map((criterion) => (
          <View key={criterion.id} style={{ gap: spacing[2] }}>
            <Text variant="label">{criterion.title}</Text>
            <Chips<string>
              accessibilityLabel={criterion.title}
              value={draft.levels[criterion.id] ?? ''}
              onChange={(levelId) => change({ levels: { ...draft.levels, [criterion.id]: levelId } })}
              chips={criterion.levels.map((level) => ({ value: level.id, label: `${level.label} · ${t('school.grading.mark.points', { points: String(level.points) })}` }))}
            />
          </View>
        ))
      )}
      <TextField
        label={t('school.grading.mark.feedback')}
        hint={t('school.grading.mark.feedbackHint')}
        value={draft.feedback}
        onChangeText={(feedback) => change({ feedback })}
        multiline
        maxLength={FEEDBACK_LIMIT}
        style={{ minHeight: 88, textAlignVertical: 'top' }}
      />
      {conflict ? (
        <Card accessibilityRole="alert" accessibilityLiveRegion="polite">
          <Text>{t('school.grading.grid.settle.conflict', { theirs: markText(conflict.theirs), mine })}</Text>
          <Button variant="ghost" label={t('school.grading.grid.settle.keepTheirs')} onPress={onDone} />
          <Button label={t('school.grading.grid.settle.useMine')} loading={busy} onPress={() => void save(conflict.theirs, onDone)} />
        </Card>
      ) : null}
      {error ? (
        <Text tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      {conflict ? null : (
        <View style={{ gap: spacing[2] }}>
          <Button label={t('mobile.grading.teacher.save')} loading={busy} disabled={rubricLoading} onPress={() => void save(current, onDone)} />
          {onNext ? <Button variant="secondary" label={t('mobile.grading.teacher.saveNext')} disabled={busy || rubricLoading} onPress={() => void save(current, onNext)} /> : null}
          <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
        </View>
      )}
    </View>
  );
}
