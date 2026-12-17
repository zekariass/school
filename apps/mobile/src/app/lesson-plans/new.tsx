import { useLocalSearchParams } from 'expo-router';

import { NewPlanScreen } from '@/components/lesson-plans/new-plan-screen';

/** A new plan (`/lesson-plans/new?schoolId=`): the school's id only, never anything a person typed. */
export default function NewLessonPlanRoute() {
  const { schoolId } = useLocalSearchParams<{ schoolId?: string }>();
  return <NewPlanScreen schoolId={schoolId} />;
}
