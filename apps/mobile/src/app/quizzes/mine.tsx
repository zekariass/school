import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { QuizCardList } from '@/components/quizzes/quiz-cards';
import { EmptyState, Screen } from '@/components/ui';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { cardsKey } from '@/lib/quizzes/keys';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The quizzes teachers gave to the student's classes, per school, as the API sends them. */
export default function MyQuizzes() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const me = useMe();
  const queryClient = useQueryClient();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  // A notification names the school; the chips still switch.
  const { schoolId } = useLocalSearchParams<{ schoolId?: string }>();
  const [picked, setPicked] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const school = refs.find((ref) => ref.schoolId === (picked ?? schoolId)) ?? refs[0];

  async function refresh() {
    if (!school) return;
    setRefreshing(true);
    try {
      await queryClient.invalidateQueries({ queryKey: cardsKey(school.schoolId) });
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
      <ScreenBand title={t('family.quizzes.title')} subtitle={t('family.quizzes.subtitle')} icon={{ ios: 'questionmark.circle', android: 'quiz' }} />
      {me.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : !school ? (
        <EmptyState icon={{ ios: 'questionmark.circle', android: 'quiz' }} title={t('family.quizzes.title')} body={t('family.quizzes.empty')} />
      ) : (
        <>
          {refs.length > 1 ? (
            <Chips accessibilityLabel={t('family.quizzes.school')} value={school.schoolId} onChange={setPicked} chips={refs.map((ref) => ({ value: ref.schoolId, label: ref.schoolName }))} />
          ) : null}
          <QuizCardList key={school.schoolId} schoolId={school.schoolId} />
        </>
      )}
    </Screen>
  );
}
