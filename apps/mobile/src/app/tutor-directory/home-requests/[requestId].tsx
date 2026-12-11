import { useLocalSearchParams } from 'expo-router';

import { FamilyRequestDetail } from '@/components/home/family-request-detail';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/home/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One home request of the family: its state, the proposal, the address and Cancel. The route holds the request id only (checked, else "nothing here"). */
export default function HomeRequestScreen() {
  const { spacing } = useAppTheme();
  const { requestId } = useLocalSearchParams<{ requestId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (isUuid(requestId) ? <FamilyRequestDetail key={requestId} requestId={requestId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
