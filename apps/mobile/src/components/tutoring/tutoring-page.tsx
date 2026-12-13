import type { ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { Screen } from '@/components/ui';
import type { DirectoryCapabilities } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { TutoringTabs, type TutoringTab } from './tutoring-tabs';

const ICON = { ios: 'graduationcap.fill', android: 'school' } as const;

/**
 * The frame of the family screens of the Tutors area: the band (on "Find a tutor" only: the other segments go straight to their
 * content under the screen's title), the segments and the screen's own content. Nothing is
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
            {active === 'find' ? <ScreenBand title={t('mobile.tutoring.title')} subtitle={t('mobile.tutoring.intro')} icon={ICON} /> : null}
            <TutoringTabs active={active} />
            {children(capabilities)}
          </View>
        )}
      </DirectoryGate>
    </Screen>
  );
}
