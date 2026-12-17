import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text } from '../../ui';

/**
 * The placeholder room of the SIMULATED video provider (local development and tests): no video, no audio, no kit. It says so and
 * leaves through the same Leave button. The screen's own `onLeave` ends the seat (there is nothing at the provider to close).
 */
export function SimulatedRoom({ onLeave }: { onLeave: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[4] }}>
      <Card accessibilityRole="summary">
        <Text variant="heading">{t('mobile.lessons.classroom.simulatedTitle')}</Text>
        <Text>{t('mobile.lessons.classroom.simulatedBody')}</Text>
      </Card>
      <Button variant="destructive" label={t('mobile.lessons.classroom.leave')} onPress={onLeave} />
    </View>
  );
}
