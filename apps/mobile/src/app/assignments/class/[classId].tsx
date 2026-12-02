import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ClassAssignmentsList } from '@/components/assignments/work-lists';
import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { Screen, Text } from '@/components/ui';
import { STATUS_LABEL } from '@/lib/assignments/labels';
import { refreshAssignments } from '@/lib/assignments/queries';
import type { AssignmentStatus } from '@/lib/assignments/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

type Filter = AssignmentStatus | 'ALL';
const FILTERS: readonly AssignmentStatus[] = ['DRAFT', 'PUBLISHED', 'CLOSED'];

/**
 * A class's assignments for its teachers: what the API lets this person read, with a status filter; opening one shows what was
 * set and the roster with the review actions. Setting new work stays on the web.
 */
export default function ClassAssignments() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { classId, schoolId } = useLocalSearchParams<{ classId: string; schoolId: string }>();
  const queryClient = useQueryClient();
  const [filter, setFilter] = useState<Filter>('ALL');
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await refreshAssignments(queryClient);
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
      <ScreenBand title={t('mobile.assignments.class.title')} subtitle={t('mobile.assignments.class.webNote')} icon={{ ios: 'checklist', android: 'assignment' }} />
      <Chips<Filter>
        accessibilityLabel={t('mobile.assignments.class.filter')}
        value={filter}
        onChange={setFilter}
        chips={[{ value: 'ALL', label: t('mobile.assignments.class.all') }, ...FILTERS.map((value) => ({ value, label: t(STATUS_LABEL[value]) }))]}
      />
      {schoolId && classId ? <ClassAssignmentsList key={filter} schoolId={schoolId} classId={classId} status={filter === 'ALL' ? null : filter} /> : <Text>{t('mobile.assignments.item.notFoundBody')}</Text>}
    </Screen>
  );
}
