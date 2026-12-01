import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useSignInSafetyLine } from '@/lib/moderation/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * "If you or someone you know is in danger": a small line on the sign-in and student-code screens, where a child who is not signed
 * in can see it (the API's emergency information is public; nothing about the person is sent). The text is the platform default
 * country's, exactly as the API wrote it; when the call fails or the country has no text, a static translated generic sentence is
 * shown (never another country's text). Memory only.
 */
export function SignInSafetyLine() {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const line = useSignInSafetyLine();
  if (line.kind === 'loading') return null;
  return (
    <View
      accessibilityRole="summary"
      accessibilityLabel={t('mobile.safety.title')}
      style={{
        gap: spacing[1],
        padding: spacing[4],
        borderRadius: radii.xl,
        borderWidth: 1,
        borderColor: colors.border,
        backgroundColor: colors.muted,
      }}>
      <Text variant="label">{t('mobile.safety.title')}</Text>
      <Text>{line.kind === 'text' ? line.text : t('mobile.safety.fallback')}</Text>
    </View>
  );
}
