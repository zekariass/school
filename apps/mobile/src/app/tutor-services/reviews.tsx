import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { TutorAreaTabs } from '@/components/lessons/tutor-area-tabs';
import { TutorReviewsView } from '@/components/reviews/tutor-reviews-view';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * "Reviews": what families said about the tutor's lessons and classes (`GET /tutoring/teaching/reviews`), with the one public reply
 * and Report. The screen holds no id and no word of a review: they stay in memory (`tutoring` root).
 */
export default function TutorReviews() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.reviews.tutor.subtitle')} icon={{ ios: 'star.fill', android: 'star' }} />
            <TutorAreaTabs active="reviews" />
            <TutorReviewsView />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
