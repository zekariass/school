import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Alert, Pressable, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { MarkSheet, type MarkSheetProps } from '@/components/grading/mark-sheet';
import { useMarkText } from '@/components/grading/mark-text';
import { NeedsConnection } from '@/components/grading/needs-connection';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, Card, EmptyState, Screen, Text } from '@/components/ui';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { ASSESSMENT_STATUS_LABEL, ASSESSMENT_TYPE_LABEL } from '@/lib/grading/labels';
import { nextStudentId, rosterRows, type RosterRow } from '@/lib/grading/marks';
import { refreshGrading, useAssessmentResults } from '@/lib/grading/queries';
import { publishAssessment } from '@/lib/grading/requests';
import { needsConnection, viewState } from '@/lib/grading/state';
import type { AssessmentResults } from '@/lib/grading/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One assessment with the class in the API's roster order. `canWrite` alone says whether marks can be entered and published; an
 * assessment of an assessment plan is published with its marklist (on the web), as the API requires. The route carries ids only.
 */
export default function AssessmentMarks() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { assessmentId, classId, schoolId } = useLocalSearchParams<{ assessmentId: string; classId: string; schoolId: string }>();
  const queryClient = useQueryClient();
  const query = useAssessmentResults(schoolId, classId, assessmentId);
  const state = viewState(query, !!query.data);
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await refreshGrading(queryClient);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      {state === 'ready' && query.data ? (
        <Marks data={query.data} schoolId={schoolId} />
      ) : state === 'offline' ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : state === 'off' ? (
        <EmptyState icon={{ ios: 'graduationcap', android: 'school' }} title={t('mobile.grading.teacher.title')} body={t('school.grading.off')} />
      ) : state === 'gone' ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.grading.gone.title')} body={t('mobile.grading.gone.body')} />
      ) : state === 'error' ? (
        <ProblemBanner error={query.error} fallbackTitle={t('school.grading.dialog.loadFailed')} fallbackBody={t('mobile.grading.tryAgain')} onRetry={() => void query.refetch()} />
      ) : (
        <ActivityIndicator color={colors.primary} />
      )}
    </Screen>
  );
}

function Marks({ data, schoolId }: { data: AssessmentResults; schoolId: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const { assessment, canWrite, students } = data;
  const markText = useMarkText(assessment.maxScore);
  const rows = rosterRows(data);
  const [target, setTarget] = useState<MarkSheetProps['target']>(null);
  const [publishing, setPublishing] = useState(false);
  const [message, setMessage] = useState<{ text: string; failed: boolean } | null>(null);
  const planned = !!assessment.assessmentPlanComponentId;
  useAnnounce(message?.text);

  const nextId = target ? nextStudentId(students, target.student.studentId) : null;
  const open = (row: RosterRow) => {
    setMessage(null);
    setTarget({ student: row.student, result: row.result });
  };

  async function publish() {
    setPublishing(true);
    setMessage(null);
    try {
      await publishAssessment(schoolId, assessment.classId, assessment.id);
      setMessage({ text: t('school.grading.dialog.published'), failed: false });
    } catch (failure) {
      setMessage({ text: needsConnection(failure) ? t('mobile.grading.teacher.offlinePublish') : (problemOf(failure)?.detail ?? t('school.grading.dialog.failed')), failed: true });
    } finally {
      setPublishing(false);
      void refreshGrading(queryClient);
    }
  }

  function confirmPublish() {
    Alert.alert(t('school.grading.dialog.confirmPublish.title'), t('school.grading.dialog.confirmPublish.body'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('school.grading.dialog.confirmPublish.confirm'), onPress: () => void publish() },
    ]);
  }

  return (
    <View style={{ gap: spacing[3] }}>
      <Card>
        <Text variant="caption">{`${t(ASSESSMENT_TYPE_LABEL[assessment.assessmentType])} · ${t(ASSESSMENT_STATUS_LABEL[assessment.status])}`}</Text>
        <Text variant="heading">{assessment.title}</Text>
        {assessment.maxScore !== undefined ? <Text variant="caption">{t('school.grading.assessments.max', { max: String(assessment.maxScore) })}</Text> : null}
        <Text variant="label">{t('school.grading.assessments.progress', { marked: assessment.counts.marked, total: assessment.counts.students })}</Text>
        {assessment.status === 'PUBLISHED' ? (
          <Text>{t('school.grading.dialog.publishedNote')}</Text>
        ) : !canWrite ? (
          <Text>{t('mobile.grading.teacher.readOnly')}</Text>
        ) : planned ? (
          <Text>{t('school.grading.dialog.inPlan')}</Text>
        ) : null}
      </Card>

      {rows.length === 0 ? <Text>{t('school.grading.grid.noStudents')}</Text> : null}
      {rows.map((row) => {
        const mark = markText(row.result);
        const content = (
          <Card>
            <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: spacing[2] }}>
              <Text variant="label" style={{ flex: 1 }}>
                {row.student.displayName}
              </Text>
              <Text>{[mark, row.result?.gradeLabel].filter(Boolean).join(' · ')}</Text>
            </View>
          </Card>
        );
        return canWrite ? (
          <Pressable
            key={row.student.studentId}
            accessibilityRole="button"
            accessibilityLabel={[row.student.displayName, mark, row.result?.gradeLabel].filter(Boolean).join(', ')}
            accessibilityHint={t('mobile.grading.teacher.editHint')}
            onPress={() => open(row)}>
            {content}
          </Pressable>
        ) : (
          <View key={row.student.studentId}>{content}</View>
        );
      })}

      {message ? (
        <Text tone={message.failed ? 'destructive' : 'primary'} accessibilityLiveRegion="polite">
          {message.text}
        </Text>
      ) : null}
      {canWrite && !planned ? <Button label={t('school.grading.dialog.publish')} loading={publishing} onPress={confirmPublish} /> : null}

      <MarkSheet
        schoolId={schoolId}
        assessment={assessment}
        target={target}
        onClose={() => setTarget(null)}
        onNext={
          nextId
            ? () => {
                const next = rows.find((row) => row.student.studentId === nextId);
                setTarget(next ? { student: next.student, result: next.result } : null);
              }
            : null
        }
      />
    </View>
  );
}
