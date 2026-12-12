import { useLocalSearchParams } from 'expo-router';
import { View } from 'react-native';

import { ClassBar, ClassDetailView } from '@/components/groups/class-detail-view';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One group class, with "Select a weekly time" fixed at the bottom. The route holds the class id only (checked, else "nothing here").
 */
export default function GroupClassScreen() {
  const { colors, spacing } = useAppTheme();
  const { classId } = useLocalSearchParams<{ classId: string }>();
  return (
    <DirectoryGate frame={(state) => <Screen edges={[]}>{state}</Screen>}>
      {() =>
        isUuid(classId) ? (
          <View style={{ flex: 1, backgroundColor: colors.background }}>
            <Screen scroll edges={[]} contentStyle={{ gap: spacing[4] }}>
              <ClassDetailView key={classId} classId={classId} />
            </Screen>
            <ClassBar classId={classId} />
          </View>
        ) : (
          <Screen edges={[]}>
            <NothingHere />
          </Screen>
        )
      }
    </DirectoryGate>
  );
}
