import { useLocalSearchParams } from 'expo-router';

import { PlaceDetail } from '@/components/groups/place-detail';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One request or place of the family in a class at a home: its state, the classes, withdraw or end, and **Show the place** on demand.
 * The route holds the place id only (checked, else "nothing here"); the venue is never in it.
 */
export default function GroupPlaceScreen() {
  const { spacing } = useAppTheme();
  const { placeId } = useLocalSearchParams<{ placeId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (isUuid(placeId) ? <PlaceDetail key={placeId} placeId={placeId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
