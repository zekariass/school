import { useLocalSearchParams } from 'expo-router';

import { EnrolmentDetail } from '@/components/groups/enrolment-detail';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One enrolment of the family: its state, the pay step, every class with Join, Cancel and the refund lines. The route holds the enrolment id only (checked, else "nothing here"). */
export default function GroupEnrolmentScreen() {
  const { spacing } = useAppTheme();
  const { enrolmentId } = useLocalSearchParams<{ enrolmentId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (isUuid(enrolmentId) ? <EnrolmentDetail key={enrolmentId} enrolmentId={enrolmentId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
