import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { TutorGroupsView } from '@/components/groups/tutor-groups-view';
import { TutorAreaTabs } from '@/components/lessons/tutor-area-tabs';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** "Group classes": the tutor's own classes and their weekly times (`GET /tutoring/teaching/group-classes`). The tab exists only once the API lets the tutor read them. */
export default function TutorGroupClasses() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.groups.tutor.subtitle')} icon={{ ios: 'person.3.fill', android: 'groups' }} />
            <TutorAreaTabs active="groups" />
            <TutorGroupsView />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
