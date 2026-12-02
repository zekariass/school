import { useLocalSearchParams } from 'expo-router';

import { ClassWeekScreen } from '@/components/timetable/class-week-screen';

/** One class's week (`/timetable/classes/{id}?date=&schoolId=`). */
export default function TimetableClassWeek() {
  const { classId, date, schoolId } = useLocalSearchParams<{ classId: string; date?: string; schoolId?: string }>();
  return <ClassWeekScreen classId={classId} date={date} schoolId={schoolId} />;
}
