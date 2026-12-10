import { useLocalSearchParams } from 'expo-router';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { ContactSection } from '@/components/tutor-inquiries/contact-section';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { ProfileView } from '@/components/tutor-directory/profile-view';
import { Failure, NeedsConnection, NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isGone } from '@/lib/tutor-directory/model';
import { useTutorProfile } from '@/lib/tutor-directory/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One tutor's public profile. The route holds the tutor id only. */
export default function TutorProfile() {
  const { spacing } = useAppTheme();
  const { tutorId } = useLocalSearchParams<{ tutorId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => <Profile tutorId={tutorId} />}</DirectoryGate>
    </Screen>
  );
}

function Profile({ tutorId }: { tutorId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const query = useTutorProfile(tutorId);
  const retry = () => void query.refetch();
  // A tutor who left the directory replaces the page, even over an answer still in memory.
  if (query.isError && isGone(query.error)) return <NothingHere />;
  if (query.data) {
    return (
      <>
        <ProfileView profile={query.data} />
        <ContactSection tutorId={tutorId} acceptingLearners={query.data.settings?.acceptingLearners} />
      </>
    );
  }
  if (query.isError) return <Failure error={query.error} fallback={t('tutorDirectory.loadFailed')} onRetry={retry} />;
  return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
}
