import { LearnersView } from '@/components/tutoring/learners-view';
import { TutoringPage } from '@/components/tutoring/tutoring-page';

/** "My children": the learners of this adult (`GET /tutoring/learners`). The route holds nothing; a child's data lives in memory only. */
export default function MyChildren() {
  return <TutoringPage active="children">{() => <LearnersView />}</TutoringPage>;
}
