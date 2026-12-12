import { EnrolmentsView } from '@/components/groups/enrolments-view';
import { TutoringPage } from '@/components/tutoring/tutoring-page';

/** "My group classes": the family's upcoming and past enrolments (`GET /tutoring/group-enrolments`), a page of My lessons. The route holds nothing. */
export default function MyGroupClasses() {
  return <TutoringPage active="lessons">{() => <EnrolmentsView />}</TutoringPage>;
}
