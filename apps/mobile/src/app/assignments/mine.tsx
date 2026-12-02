import { useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { StudentWorkList } from '@/components/assignments/work-lists';
import { PendingBanner } from '@/components/assignments/pending-banner';
import { Chips } from '@/components/feed/chips';
import { ScreenBand } from '@/components/band';
import { EmptyState, Screen } from '@/components/ui';
import { refreshAssignments } from '@/lib/assignments/queries';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * A student's own work: to do, handed in and done, for each of their schools. Nothing is kept on the phone: without a connection
 * the lists say they need one (a hand-in already made is kept in the app's memory and sent when the phone is back online).
 */
export default function MyAssignments() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const me = useMe();
  const queryClient = useQueryClient();
  const schools = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const [picked, setPicked] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const current = schools.find((school) => school.schoolId === picked) ?? schools[0];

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
      <ScreenBand title={t('mobile.assignments.mine.title')} icon={{ ios: 'checklist', android: 'assignment' }} />
      <PendingBanner />
      {me.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : !current ? (
        <EmptyState icon={{ ios: 'checklist', android: 'assignment' }} title={t('mobile.assignments.mine.noSchoolTitle')} body={t('mobile.assignments.mine.noSchoolBody')} />
      ) : (
        <>
          {schools.length > 1 ? (
            <Chips accessibilityLabel={t('mobile.assignments.mine.school')} value={current.schoolId} onChange={setPicked} chips={schools.map((school) => ({ value: school.schoolId, label: school.schoolName }))} />
          ) : null}
          <StudentWorkList key={current.schoolId} schoolId={current.schoolId} studentId={current.studentId} forGuardian={false} />
        </>
      )}
    </Screen>
  );
}
