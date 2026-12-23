import { useQueryClient } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Pressable, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { NeedsConnection } from '@/components/grading/needs-connection';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, Card, EmptyState, Screen, Tag, Text } from '@/components/ui';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { ASSESSMENT_STATUS_LABEL, ASSESSMENT_TYPE_LABEL } from '@/lib/grading/labels';
import { refreshGrading, useAssessments } from '@/lib/grading/queries';
import { viewState } from '@/lib/grading/state';
import type { Assessment, AssessmentStatus } from '@/lib/grading/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

type Filter = AssessmentStatus | 'ALL';
const FILTERS: readonly AssessmentStatus[] = ['DRAFT', 'OPEN', 'GRADING', 'PUBLISHED'];
const ICON = { ios: 'graduationcap', android: 'school' } as const;

/**
 * A class's assessments for the people who grade it: what the API lets this person read (a subject teacher sees their subject),
 * with a status filter. Creating assessments, period grades, plans and marklists stay on the web.
 */
export default function ClassAssessments() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { classId, schoolId } = useLocalSearchParams<{ classId: string; schoolId: string }>();
  const queryClient = useQueryClient();
  const [filter, setFilter] = useState<Filter>('ALL');
  const [refreshing, setRefreshing] = useState(false);
  const { query, assessments } = useAssessments(schoolId, classId, filter === 'ALL' ? null : filter);
  const state = viewState(query, assessments.length > 0);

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
      <ScreenBand title={t('mobile.grading.teacher.title')} subtitle={t('mobile.grading.teacher.webNote')} icon={ICON} />
      <Chips<Filter>
        accessibilityLabel={t('school.grading.assessments.filter')}
        value={filter}
        onChange={setFilter}
        chips={[{ value: 'ALL', label: t('school.grading.assessments.all') }, ...FILTERS.map((value) => ({ value, label: t(ASSESSMENT_STATUS_LABEL[value]) }))]}
      />
      {state === 'loading' ? (
        <ActivityIndicator color={colors.primary} />
      ) : state === 'offline' ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : state === 'off' ? (
        <EmptyState icon={ICON} title={t('mobile.grading.teacher.title')} body={t('school.grading.off')} />
      ) : state === 'gone' ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.grading.gone.title')} body={t('mobile.grading.gone.body')} />
      ) : state === 'error' ? (
        <ProblemBanner error={query.error} fallbackTitle={t('school.grading.assessments.loadFailed')} fallbackBody={t('mobile.grading.tryAgain')} onRetry={() => void query.refetch()} />
      ) : state === 'empty' ? (
        <EmptyState icon={ICON} title={t('mobile.grading.teacher.title')} body={filter === 'ALL' ? t('mobile.grading.teacher.empty') : t('school.grading.assessments.emptyFiltered')} />
      ) : (
        <>
          {assessments.map((assessment) => (
            <AssessmentRow key={assessment.id} assessment={assessment} schoolId={schoolId} />
          ))}
          {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.grading.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
        </>
      )}
    </Screen>
  );
}

function AssessmentRow({ assessment, schoolId }: { assessment: Assessment; schoolId: string }) {
  const t = useTranslations();
  const formatDate = useFormatCivilDate();
  const facts = [t(ASSESSMENT_TYPE_LABEL[assessment.assessmentType]), t(ASSESSMENT_STATUS_LABEL[assessment.status]), assessment.assessedOn ? formatDate(assessment.assessedOn) : null]
    .filter(Boolean)
    .join(' · ');
  const progress = t('school.grading.assessments.progress', { marked: assessment.counts.marked, total: assessment.counts.students });
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[assessment.title, facts, progress].join(', ')}
      onPress={() => router.push({ pathname: '/grading/assessment/[assessmentId]', params: { assessmentId: assessment.id, classId: assessment.classId, schoolId } })}>
      <Card>
        <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
          <Text variant="caption" style={{ flex: 1 }}>
            {[t(ASSESSMENT_TYPE_LABEL[assessment.assessmentType]), assessment.assessedOn ? formatDate(assessment.assessedOn) : null].filter(Boolean).join(' · ')}
          </Text>
          <Tag label={t(ASSESSMENT_STATUS_LABEL[assessment.status])} tone={assessment.status === 'PUBLISHED' ? 'success' : assessment.status === 'GRADING' ? 'warning' : assessment.status === 'OPEN' ? 'info' : 'neutral'} />
        </View>
        <Text variant="heading">{assessment.title}</Text>
        {assessment.maxScore !== undefined ? <Text variant="caption">{t('school.grading.assessments.max', { max: String(assessment.maxScore) })}</Text> : null}
        <Text variant="label">{progress}</Text>
      </Card>
    </Pressable>
  );
}
