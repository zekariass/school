import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { StudentProgress } from '@/components/curriculum/progress-view';
import { ProblemBanner } from '@/components/problem-banner';
import { RosterGrid } from '@/components/roster-grid';
import { Button, EmptyState, Screen, Text } from '@/components/ui';
import { canOfferMastery, classOffersProgress } from '@/lib/curriculum/model';
import { useCapabilities, useRefreshCurriculum } from '@/lib/curriculum/queries';
import { useMyClass, useRoster } from '@/lib/people/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

const ICON = { ios: 'chart.bar.fill', android: 'bar_chart' } as const;

/**
 * A class's learning progress for its teachers: choose a student, read their levels and evidence and, for a teacher who may
 * decide (not an assistant), record a level. The roster is the class's own list; the choice lives in state only (the route
 * carries the class id and nothing else). The API decides again on every read and write.
 */
export default function ClassProgress() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { classId } = useLocalSearchParams<{ classId: string }>();
  const { cls, query: mine } = useMyClass(classId);
  const capabilities = useCapabilities(cls?.role === 'TEACHER' ? cls.schoolId : undefined);
  const roster = useRoster(cls?.schoolId, classId);
  const refreshCurriculum = useRefreshCurriculum();
  const [selected, setSelected] = useState<{ id: string; name: string } | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([refreshCurriculum(), roster.refetch()]);
    } finally {
      setRefreshing(false);
    }
  }

  const offered = classOffersProgress(cls, capabilities.data);
  const students = roster.data ?? [];

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={t('mobile.curriculum.title')} subtitle={cls ? t('mobile.curriculum.class.subtitle') : null} icon={ICON} />
      {!cls && mine.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : !cls || cls.role !== 'TEACHER' ? (
        <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.classes.notFoundTitle')} body={t('mobile.classes.notFoundBody')} />
      ) : capabilities.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : capabilities.isError ? (
        <ProblemBanner error={capabilities.error} fallbackTitle={t('mobile.curriculum.loadFailed')} fallbackBody={t('mobile.curriculum.tryAgain')} onRetry={() => void capabilities.refetch()} />
      ) : !offered ? (
        <EmptyState icon={ICON} title={t('mobile.curriculum.title')} body={t('mobile.curriculum.off')} />
      ) : selected ? (
        <>
          <Text variant="heading">{selected.name}</Text>
          <Button variant="ghost" label={t('mobile.curriculum.class.another')} onPress={() => setSelected(null)} />
          <StudentProgress key={selected.id} schoolId={cls.schoolId} studentId={selected.id} studentName={selected.name} canRecord={canOfferMastery(capabilities.data, classId)} />
        </>
      ) : roster.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : roster.isError && !roster.data ? (
        <ProblemBanner error={roster.error} fallbackTitle={t('mobile.classes.rosterErrorTitle')} fallbackBody={t('mobile.classes.rosterErrorBody')} onRetry={() => void roster.refetch()} />
      ) : students.length === 0 ? (
        <EmptyState icon={ICON} title={t('mobile.curriculum.title')} body={t('mobile.curriculum.class.empty')} />
      ) : (
        <>
          <Text>{t('mobile.curriculum.class.help')}</Text>
          <RosterGrid students={students} onSelect={(student) => setSelected({ id: student.id, name: student.name })} />
        </>
      )}
    </Screen>
  );
}
