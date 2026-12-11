import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { TutorAreaTabs } from '@/components/lessons/tutor-area-tabs';
import { TutorLessonsView } from '@/components/lessons/tutor-lessons-view';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** "Lessons": the tutor's paid individual lessons (`GET /tutoring/lessons`): the learner as first name, age band and grade only. */
export default function TutorLessons() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.lessons.tutor.lessonsSubtitle')} icon={{ ios: 'calendar', android: 'calendar_month' }} />
            <TutorAreaTabs active="lessons" />
            <TutorLessonsView />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
