import { useLocalSearchParams } from 'expo-router';

import { ExamScreen } from '@/components/exams/exam-screen';

/** One online exam. The route carries ids only; nothing of the paper is ever in an address or a title. */
export default function ExamSitting() {
  const { sittingId, schoolId } = useLocalSearchParams<{ sittingId: string; schoolId: string }>();
  return <ExamScreen key={sittingId} schoolId={schoolId} sittingId={sittingId} />;
}
