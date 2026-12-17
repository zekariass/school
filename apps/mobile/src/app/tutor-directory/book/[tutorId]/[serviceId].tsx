import { useLocalSearchParams } from 'expo-router';

import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { ConfirmView } from '@/components/lessons/confirm-view';
import { Screen } from '@/components/ui';
import { parseBookingParams } from '@/lib/lessons/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Confirm a lesson before it is held. The route holds two ids (the tutor and the service), the start as an instant and the length in
 * minutes: never a name, a child or a price. Anything else is "nothing here" and no request is made.
 */
export default function ConfirmLesson() {
  const { spacing } = useAppTheme();
  const params = useLocalSearchParams<{ tutorId: string; serviceId: string; start?: string; minutes?: string }>();
  const link = parseBookingParams({ tutorId: params.tutorId, serviceId: params.serviceId, start: params.start, minutes: params.minutes });
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (link ? <ConfirmView link={link} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
