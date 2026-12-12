import { GroupClassesView } from '@/components/groups/group-classes-view';
import { TutoringPage } from '@/components/tutoring/tutoring-page';

/**
 * "Group classes": the small weekly online classes the API lists (`GET /tutoring/group-classes`). The route holds nothing; the search
 * is asked for with a button or a subject chip, and the API says when group classes are not open in this country.
 */
export default function GroupClasses() {
  return <TutoringPage active="groups">{(capabilities) => <GroupClassesView capabilities={capabilities} />}</TutoringPage>;
}
