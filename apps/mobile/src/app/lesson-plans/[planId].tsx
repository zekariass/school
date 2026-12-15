import { useLocalSearchParams } from 'expo-router';

import { PlanScreen } from '@/components/lesson-plans/plan-screen';

/** One plan (`/lesson-plans/{planId}?schoolId=`): ids only, never anything about the plan. */
export default function LessonPlanRoute() {
  const { planId, schoolId } = useLocalSearchParams<{ planId: string; schoolId?: string }>();
  return <PlanScreen planId={planId} schoolId={schoolId} />;
}
