import { useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { ExamCardList } from '@/components/exams/exam-cards';
import { Chips } from '@/components/feed/chips';
import { EmptyState, Screen } from '@/components/ui';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { examCardsKey } from '@/lib/exams/keys';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The online exams of the student's classes, per school, as the API sends them. */
export default function MyExams() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const me = useMe();
  const queryClient = useQueryClient();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const [picked, setPicked] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const school = refs.find((ref) => ref.schoolId === picked) ?? refs[0];

  async function refresh() {
    if (!school) return;
    setRefreshing(true);
    try {
      await queryClient.invalidateQueries({ queryKey: examCardsKey(school.schoolId) });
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
      <ScreenBand title={t('mobile.exams.title')} subtitle={t('mobile.exams.subtitle')} icon={{ ios: 'doc.text', android: 'assignment' }} />
      {me.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : !school ? (
        <EmptyState icon={{ ios: 'doc.text', android: 'assignment' }} title={t('mobile.exams.title')} body={t('mobile.exams.empty')} />
      ) : (
        <>
          {refs.length > 1 ? (
            <Chips accessibilityLabel={t('family.quizzes.school')} value={school.schoolId} onChange={setPicked} chips={refs.map((ref) => ({ value: ref.schoolId, label: ref.schoolName }))} />
          ) : null}
          <ExamCardList key={school.schoolId} schoolId={school.schoolId} />
        </>
      )}
    </Screen>
  );
}
