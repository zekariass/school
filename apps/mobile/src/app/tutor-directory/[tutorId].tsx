import { useLocalSearchParams } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ContactSection } from '@/components/tutor-inquiries/contact-section';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { ProfileView } from '@/components/tutor-directory/profile-view';
import { Failure, NeedsConnection, NothingHere } from '@/components/tutor-directory/states';
import { HomeRequestCard } from '@/components/home/request-card';
import { BookingBar } from '@/components/tutoring/booking-bar';
import { Screen } from '@/components/ui';
import { isGone } from '@/lib/tutor-directory/model';
import { useTutorProfile } from '@/lib/tutor-directory/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One tutor's public profile, with the booking bar fixed at the bottom. The route holds the tutor id only. The bar sits below the
 * scroll, so it stays in view while the profile is read.
 */
export default function TutorProfile() {
  const { spacing } = useAppTheme();
  const { tutorId } = useLocalSearchParams<{ tutorId: string }>();
  return (
    <DirectoryGate frame={(state) => <Screen edges={[]}>{state}</Screen>}>
      {() => <Profile tutorId={tutorId} contentGap={spacing[4]} />}
    </DirectoryGate>
  );
}

function Profile({ tutorId, contentGap }: { tutorId: string; contentGap: number }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const query = useTutorProfile(tutorId);
  const retry = () => void query.refetch();
  const body = (() => {
    // A tutor who left the directory replaces the page, even over an answer still in memory.
    if (query.isError && isGone(query.error)) return <NothingHere />;
    if (query.data) {
      return (
        <>
          <ProfileView profile={query.data} />
          <HomeRequestCard tutorId={tutorId} services={query.data.services} />
          <ContactSection tutorId={tutorId} acceptingLearners={query.data.settings?.acceptingLearners} />
        </>
      );
    }
    if (query.isError) return <Failure error={query.error} fallback={t('tutorDirectory.loadFailed')} onRetry={retry} />;
    return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  })();
  const showBar = query.data && !(query.isError && isGone(query.error));
  return (
    <View style={{ flex: 1, backgroundColor: colors.background }}>
      <Screen scroll edges={[]} contentStyle={{ gap: contentGap }}>
        {body}
      </Screen>
      {showBar ? <BookingBar profile={query.data!} /> : null}
    </View>
  );
}
