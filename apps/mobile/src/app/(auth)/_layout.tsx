import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

export default function AuthLayout() {
  const t = useTranslations();
  const { colors, text } = useAppTheme();
  const header = {
    headerShown: true,
    headerBackButtonDisplayMode: 'minimal',
    headerTintColor: colors.foreground,
    headerStyle: { backgroundColor: colors.background },
    headerTitleStyle: { color: colors.foreground, fontFamily: text('label').fontFamily },
    headerShadowVisible: false,
  } as const;
  return (
    <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.background } }}>
      <Stack.Screen name="sign-in" />
      <Stack.Screen name="verify" options={{ ...header, title: t('mobile.verify.title'), headerTitle: '' }} />
      <Stack.Screen name="student-code" options={{ ...header, title: t('mobile.studentCode.title') }} />
      <Stack.Screen name="password-sign-in" options={{ ...header, title: t('auth.passwordSignIn.title'), headerTitle: '' }} />
      {/* U-51: the second step of a sign-in of an account with a second factor. */}
      <Stack.Screen name="second-factor" options={{ ...header, title: t('secondFactor.signIn.title') }} />
    </Stack>
  );
}
