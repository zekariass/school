import { MyLessonsView } from '@/components/lessons/my-lessons-view';
import { TutoringPage } from '@/components/tutoring/tutoring-page';

/** "My lessons": the family's upcoming and past individual lessons (`GET /tutoring/bookings`). The route holds nothing. */
export default function MyLessons() {
  return <TutoringPage active="lessons">{() => <MyLessonsView />}</TutoringPage>;
}
