import type { ReactNode } from 'react';
import { View } from 'react-native';

import { DirectoryGate } from '@/components/tutor-directory/gate';
import { Screen } from '@/components/ui';
import type { DirectoryCapabilities } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { TutoringTabs, type TutoringTab } from './tutoring-tabs';

/**
 * The frame of the family screens of the Tutors area: the segments and the screen's own content ("Find a tutor" opens with its own
 * hero). Nothing is drawn unless the directory's capabilities say this person may use it (a student, an unverified adult, a
 * country with the directory off see "nothing here" or the not-verified sentence and no segments).
 */
export function TutoringPage({ active, children }: { active: TutoringTab; children: (capabilities: DirectoryCapabilities) => ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>
        {(capabilities) => (
          <View style={{ gap: spacing[4] }}>
            <TutoringTabs active={active} />
            {children(capabilities)}
          </View>
        )}
      </DirectoryGate>
    </Screen>
  );
}
