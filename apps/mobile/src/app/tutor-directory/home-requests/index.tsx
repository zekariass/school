import { FamilyRequestsView } from '@/components/home/family-requests-view';
import { TutoringPage } from '@/components/tutoring/tutoring-page';

/** "My home requests": the family's requests to tutors who come to the learner's home (`GET /tutoring/home-requests`). The route holds nothing. */
export default function MyHomeRequests() {
  return <TutoringPage active="lessons">{() => <FamilyRequestsView />}</TutoringPage>;
}
