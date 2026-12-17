import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { TutorAreaTabs } from '@/components/lessons/tutor-area-tabs';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { VerificationView } from '@/components/tutor-services/verification-view';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * "Verification": what the country asks of the tutor, the state of each document and where one expires (a police clearance), with the
 * upload of a new photo to renew or replace it (`GET /tutors/me/verification`). The screen holds no document, date or reason in its
 * route or title: they stay in memory (`tutoring` root).
 */
export default function TutorVerification() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.tutorVerification.subtitle')} icon={{ ios: 'checkmark.shield.fill', android: 'verified_user' }} />
            <TutorAreaTabs active="verification" />
            <VerificationView />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
