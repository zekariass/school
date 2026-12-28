import { useMutation } from '@tanstack/react-query';
import { router } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { AuthHero } from '@/components/auth/auth-hero';
import { PasswordField } from '@/components/auth/password-field';
import { SignInSafetyLine } from '@/components/moderation/sign-in-safety-line';
import { PhoneCountryPicker } from '@/components/phone-country-picker';
import { Button, Notice, Screen, Text, TextField } from '@/components/ui';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { passwordSignInMessageFor, type PasswordSignInMessage } from '@/lib/auth/auth-problems';
import { signInWithPassword } from '@/lib/auth/auth-requests';
import { holdChallenge } from '@/lib/auth/second-factor';
import { formatCountdown, nowMs, secondsLeft } from '@/lib/auth/otp-timer';
import { useNow } from '@/lib/auth/use-now';
import { usePhoneCountry } from '@/lib/country/use-phone-country';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

interface Failure {
  message: PasswordSignInMessage;
  /** Epoch ms until a rate limit lifts. */
  until?: number;
}

/**
 * Sign-in with a username, phone number or e-mail address and a password: older students whose school set a username and
 * password, and anyone who set a password of their own. The password lives only in this screen's state and is cleared after a
 * refusal; every refusal is one sentence, as the API answers. A person whose school chose the password is then asked for their
 * own (the root layout's required change).
 */
export default function PasswordSignInScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { completeSignIn, endReason, dismissEndReason } = useSession();
  const phoneCountry = usePhoneCountry();
  const now = useNow();
  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [missing, setMissing] = useState({ identifier: false, password: false });
  const [failure, setFailure] = useState<Failure>();
  const blockedFor = failure?.until ? secondsLeft(failure.until, now) : 0;

  const login = useMutation({
    networkMode: 'always',
    retry: false,
    gcTime: 0,
    mutationFn: async (): Promise<'signedIn' | 'secondFactor'> => {
      const outcome = await signInWithPassword(identifier, password, phoneCountry.country?.code);
      // U-51: an account with a second factor is asked for it first; the challenge stays in memory only.
      if (outcome.kind === 'secondFactor') {
        holdChallenge(outcome.challengeToken, outcome.expiresIn);
        return 'secondFactor';
      }
      await completeSignIn(outcome.tokens, 'password');
      return 'signedIn';
    },
    onSuccess: (result) => {
      setPassword('');
      if (result === 'secondFactor') router.push({ pathname: '/second-factor', params: { via: 'password' } });
      else router.replace('/');
    },
    onError: (error) => {
      const message = passwordSignInMessageFor(error);
      const seconds = message.key === 'mobile.verify.errors.rateLimited' ? message.values?.seconds : undefined;
      setFailure({ message, ...(seconds ? { until: nowMs() + seconds * 1000 } : {}) });
      setPassword('');
    },
  });

  function submit() {
    if (login.isPending || blockedFor > 0) return;
    const empty = { identifier: identifier.trim() === '', password: password === '' };
    setMissing(empty);
    if (empty.identifier || empty.password) return;
    setFailure(undefined);
    login.mutate();
  }

  const failureText =
    failure && (!failure.until || blockedFor > 0)
      ? failure.until
        ? t(failure.message.key, { seconds: blockedFor })
        : t(failure.message.key, failure.message.values)
      : undefined;
  useAnnounce(failure ? t(failure.message.key, failure.message.values) : undefined);

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <AuthHero title={t('auth.passwordSignIn.title')} subtitle={t('auth.passwordSignIn.subtitle')} />

      {endReason ? (
        <Notice
          tone="info"
          accessibilityRole="alert"
          accessibilityLiveRegion="polite"
          action={<Button variant="ghost" size="dense" fullWidth={false} label={t('common.done')} onPress={dismissEndReason} />}>
          {t('mobile.session.notice.expired')}
        </Notice>
      ) : null}

      <View style={{ gap: spacing[4] }}>
        {phoneCountry.showPicker ? (
          <PhoneCountryPicker
            countries={phoneCountry.countries}
            value={phoneCountry.country?.code}
            onChange={phoneCountry.select}
            disabled={login.isPending}
          />
        ) : null}
        <TextField
          label={t('auth.passwordSignIn.identifier')}
          error={missing.identifier ? t('validation.required') : undefined}
          value={identifier}
          onChangeText={(value) => {
            setIdentifier(value);
            if (missing.identifier) setMissing((m) => ({ ...m, identifier: false }));
          }}
          autoCapitalize="none"
          autoCorrect={false}
          spellCheck={false}
          textContentType="username"
          autoComplete="username"
          maxLength={254}
          returnKeyType="next"
          editable={!login.isPending}
        />
        <PasswordField
          label={t('auth.password')}
          error={missing.password ? t('validation.required') : undefined}
          value={password}
          onChangeText={(value) => {
            setPassword(value);
            if (missing.password) setMissing((m) => ({ ...m, password: false }));
          }}
          textContentType="password"
          autoComplete="current-password"
          maxLength={128}
          returnKeyType="go"
          onSubmitEditing={submit}
          editable={!login.isPending}
        />

        {failureText ? (
          <Notice tone={failure?.until ? 'warning' : 'danger'} accessibilityRole="alert" accessibilityLiveRegion="polite">
            {failureText}
          </Notice>
        ) : null}

        <Button
          label={blockedFor > 0 ? t('auth.tryAgainAfter', { time: formatCountdown(blockedFor) }) : t('auth.signIn')}
          onPress={submit}
          loading={login.isPending}
          disabled={blockedFor > 0}
        />
      </View>

      <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: spacing[2] }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ paddingTop: 2 }}>
          <SymbolView name={{ ios: 'questionmark.circle', android: 'help', web: 'help' }} size={14} tintColor={colors.mutedForeground} />
        </View>
        <Text variant="caption" style={{ flex: 1 }}>
          {t('auth.passwordSignIn.forgot')}
        </Text>
      </View>
      <Button
        variant="secondary"
        label={t('auth.passwordSignIn.useCode')}
        onPress={() => (router.canGoBack() ? router.back() : router.replace('/(auth)/sign-in'))}
      />

      <SignInSafetyLine />
    </Screen>
  );
}
