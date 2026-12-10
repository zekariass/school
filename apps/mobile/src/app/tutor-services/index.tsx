import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { ServicesList } from '@/components/tutor-services/services-view';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** "My services": the tutor's individual lessons, prices and rules (`/tutors/me/services`). */
export default function TutorServices() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.tutorServices.subtitle')} icon={{ ios: 'slider.horizontal.3', android: 'tune' }} />
            <ServicesList />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
