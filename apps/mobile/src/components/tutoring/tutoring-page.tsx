import type { ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { DirectoryGate } from '@/components/tutor-directory/gate';
import { Screen, Text } from '@/components/ui';
import type { DirectoryCapabilities } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { TutoringTabs, type TutoringTab } from './tutoring-tabs';

/**
 * The frame of the family screens of the Tutors area: the one-line intro (on "Find a tutor" only: the stack header already says
 * "Tutors", so there is no band repeating it and results start higher), the segments and the screen's own content. Nothing is
 * drawn unless the directory's capabilities say this person may use it (a student, an unverified adult, a country with the
 * directory off see "nothing here" or the not-verified sentence and no segments).
 */
export function TutoringPage({ active, children }: { active: TutoringTab; children: (capabilities: DirectoryCapabilities) => ReactNode }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>
        {(capabilities) => (
          <View style={{ gap: spacing[4] }}>
            {active === 'find' ? (
              <Text tone="muted" accessibilityRole="summary">
                {t('mobile.tutoring.intro')}
              </Text>
            ) : null}
            <TutoringTabs active={active} />
            {children(capabilities)}
          </View>
        )}
      </DirectoryGate>
    </Screen>
  );
}
