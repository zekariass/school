import { router, useLocalSearchParams } from 'expo-router';
import { ActivityIndicator, KeyboardAvoidingView, Platform } from 'react-native';
import { useTranslations } from 'use-intl';

import { StartForm } from '@/components/tutor-inquiries/start-form';
import { Failure, NothingHere } from '@/components/tutor-inquiries/states';
import { Screen } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { mayStart } from '@/lib/tutor-inquiries/model';
import { useInquiryCapabilities } from '@/lib/tutor-inquiries/queries';
import { useTutorProfile } from '@/lib/tutor-directory/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The first message to one tutor. The route holds the tutor id only. Nothing is drawn unless the API's capabilities say this person
 * may contact tutors and sent the notice to show; the tutor's name and subjects come from the same public profile the directory
 * showed (read again only if it is no longer in memory).
 */
export default function ContactTutor() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { tutorId } = useLocalSearchParams<{ tutorId: string }>();
  const capabilities = useInquiryCapabilities();
  const profile = useTutorProfile(tutorId);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  const content = (() => {
    if (capabilities.isError) {
      const gone = capabilities.error instanceof ApiRequestError && capabilities.error.status === 404;
      return gone ? <NothingHere onBack={back} /> : <Failure error={capabilities.error} onRetry={() => void capabilities.refetch()} />;
    }
    if (profile.isError) {
      const gone = profile.error instanceof ApiRequestError && profile.error.status === 404;
      return gone ? <NothingHere onBack={back} /> : <Failure error={profile.error} onRetry={() => void profile.refetch()} />;
    }
    if (!capabilities.data || !profile.data) return <ActivityIndicator color={colors.primary} />;
    // The API's word: it may not (a tutor, an unverified account, a country without the notice): nothing of the form is drawn.
    if (!mayStart(capabilities.data)) return <NothingHere onBack={back} />;
    const subjects = [...new Set((profile.data.subjects ?? []).map((subject) => subject.name?.trim() ?? '').filter(Boolean))];
    return (
      <StartForm
        tutorId={tutorId!}
        tutorName={profile.data.displayName ?? t('mobile.tutorInquiries.tutorFallback')}
        subjects={subjects}
        capabilities={capabilities.data}
        notice={capabilities.data.familyNotice}
      />
    );
  })();

  return (
    <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : undefined} style={{ flex: 1, backgroundColor: colors.background }}>
      <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
        {content}
      </Screen>
    </KeyboardAvoidingView>
  );
}
