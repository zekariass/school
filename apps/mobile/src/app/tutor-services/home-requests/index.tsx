import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { TutorRequestsView } from '@/components/home/tutor-requests-view';
import { TutorAreaTabs } from '@/components/lessons/tutor-area-tabs';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** "Home requests": families asking the tutor to come to a learner's home (`GET /tutors/me/home-requests`): the learner as first name, age band and grade only. */
export default function TutorHomeRequests() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.home.tutorList.subtitle')} icon={{ ios: 'house.fill', android: 'home' }} />
            <TutorAreaTabs active="home" />
            <TutorRequestsView />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
