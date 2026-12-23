import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Failure, NeedsConnection } from '@/components/tutor-directory/states';
import { TutorCard } from '@/components/tutor-directory/tutor-card';
import { TutoringPage } from '@/components/tutoring/tutoring-page';
import { Button, EmptyState } from '@/components/ui';
import { useSavedTutors } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * "Saved": the tutors this person saved who are in the directory now, as the same cards as the search (a tutor who leaves the
 * directory drops out and comes back when listed again; the API says so). A page at a time, kept in memory only.
 */
export default function SavedTutors() {
  return <TutoringPage active="saved">{() => <Saved />}</TutoringPage>;
}

function Saved() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const saved = useSavedTutors();
  const retry = () => void saved.refetch();
  if (saved.isError && !saved.data) return <Failure error={saved.error} fallback={t('mobile.tutoring.saved.loadFailed')} onRetry={retry} />;
  if (!saved.data) return saved.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const cards = saved.data.pages.flatMap((page) => page.items);
  if (cards.length === 0) {
    return <EmptyState icon={{ ios: 'heart', android: 'favorite' }} title={t('mobile.tutoring.saved.emptyTitle')} body={t('mobile.tutoring.saved.emptyBody')} />;
  }
  return (
    <View accessibilityLabel={t('mobile.tutoring.saved.list')} style={{ gap: spacing[3] }}>
      {cards.map((card) => (
        <TutorCard key={card.tutorId} card={card} />
      ))}
      {saved.isError ? <Failure error={saved.error} fallback={t('mobile.tutoring.saved.loadFailed')} onRetry={() => void saved.fetchNextPage()} /> : null}
      {saved.hasNextPage && !saved.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={saved.isFetchingNextPage} onPress={() => void saved.fetchNextPage()} /> : null}
    </View>
  );
}
