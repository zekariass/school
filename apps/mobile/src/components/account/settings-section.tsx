import type { ReactNode } from 'react';
import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { SectionLabel, Text } from '../ui';

/** One section of the settings: an overline with a rule, an optional line of help and the controls under it (no card around them: each control has its own frame). */
export function SettingsSection({ title, hint, children }: { title: string; hint?: string | undefined; children: ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={title} />
      {hint ? (
        <Text variant="callout" tone="muted">
          {hint}
        </Text>
      ) : null}
      {children}
    </View>
  );
}
