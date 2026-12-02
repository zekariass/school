import { useLocalSearchParams } from 'expo-router';

import { MyLessonsScreen } from '@/components/timetable/my-lessons-screen';

/** "My lessons" (`/timetable?date=&schoolId=&studentId=`): ids and a plain date only, never anything about a lesson. */
export default function TimetableIndex() {
  const { date, schoolId, studentId } = useLocalSearchParams<{ date?: string; schoolId?: string; studentId?: string }>();
  return <MyLessonsScreen date={date} schoolId={schoolId} studentId={studentId} />;
}
