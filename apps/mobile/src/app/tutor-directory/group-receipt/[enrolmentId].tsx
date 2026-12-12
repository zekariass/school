import { useLocalSearchParams } from 'expo-router';

import { GroupReceiptView } from '@/components/groups/group-receipt-view';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The receipt of one paid enrolment (`GET /tutoring/group-enrolments/{id}/receipt`). The route holds the enrolment id only (checked, else "nothing here"). */
export default function GroupReceiptScreen() {
  const { spacing } = useAppTheme();
  const { enrolmentId } = useLocalSearchParams<{ enrolmentId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (isUuid(enrolmentId) ? <GroupReceiptView key={enrolmentId} enrolmentId={enrolmentId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
