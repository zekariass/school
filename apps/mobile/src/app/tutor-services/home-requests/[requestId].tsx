import { useLocalSearchParams } from 'expo-router';

import { TutorRequestDetail } from '@/components/home/tutor-request-detail';
import { NothingHere } from '@/components/tutor-directory/states';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/home/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One home request as the tutor sees it: accept, decline, propose, complete, cancel and the address on demand. The route holds the request id only (checked, else "nothing here"). */
export default function TutorHomeRequestScreen() {
  const { spacing } = useAppTheme();
  const { requestId } = useLocalSearchParams<{ requestId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>{() => (isUuid(requestId) ? <TutorRequestDetail key={requestId} requestId={requestId} /> : <NothingHere />)}</TutorGate>
    </Screen>
  );
}
