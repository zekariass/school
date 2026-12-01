import { colors as tokens } from '@school/design-tokens';
import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { Button, Text } from '../ui';

/**
 * "Load full quality": offered in a picture viewer while the data saver holds the picture back (it opened SMALL). Tapping it
 * lets this viewer, and only this one, load the MEDIUM rendition. `dark` is for the always-dark full-screen viewers.
 */
export function LoadFullQuality({ onPress, dark = false }: { onPress: () => void; dark?: boolean }) {
  const t = useTranslations();
  if (!dark) return <Button variant="ghost" fullWidth={false} label={t('mobile.dataSaver.loadFull')} accessibilityHint={t('mobile.dataSaver.loadFullHint')} onPress={onPress} />;
  const palette = tokens.dark;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.dataSaver.loadFull')}
      accessibilityHint={t('mobile.dataSaver.loadFullHint')}
      onPress={onPress}
      hitSlop={8}
      style={{ minHeight: 44, paddingHorizontal: 16, borderRadius: 22, alignItems: 'center', justifyContent: 'center', backgroundColor: palette.card }}>
      <Text variant="label" style={{ color: palette.foreground }}>
        {t('mobile.dataSaver.loadFull')}
      </Text>
    </Pressable>
  );
}
