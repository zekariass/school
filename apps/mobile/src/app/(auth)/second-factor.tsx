import { useMutation } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useEffect, useRef, useState, type ComponentRef } from 'react';
import { TextInput } from 'react-native';
import { useTranslations } from 'use-intl';

import { parseSecondFactorCode } from '@school/validation/second-factor';

import { AuthHero } from '@/components/auth/auth-hero';
import { SecondFactorField } from '@/components/auth/second-factor-field';
import { Button, Screen, Text } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { authMessageFor } from '@/lib/auth/auth-problems';
import { verifySecondFactor } from '@/lib/auth/auth-requests';
import { dropChallenge, heldChallenge } from '@/lib/auth/second-factor';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The held challenge is gone (expired, or the screen was opened without one). */
class ChallengeGone extends Error {}

/**
 * The second step of a sign-in (U-51): the first step (a code or a password) was right and the account has a second factor. The
 * challenge is held in memory only (`lib/auth/second-factor.ts`; never a route param); the person types the code of their
 * authenticator app or a recovery code. When the challenge is spent or expired the person signs in again. Setting the factor up
 * happens on the web (account page); the phone only answers it.
 */
export default function SecondFactorScreen() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { completeSignIn } = useSession();
  const params = useLocalSearchParams<{ via?: string }>();
  const method = params.via === 'password' ? 'password' : 'otp';
  const input = useRef<ComponentRef<typeof TextInput>>(null);
  const [code, setCode] = useState('');
  const [recovery, setRecovery] = useState(false);
  const [failure, setFailure] = useState<string>();
  const [over, setOver] = useState(() => heldChallenge() === null);

  // Leaving the screen ends the attempt: the challenge is not kept for later.
  useEffect(() => () => dropChallenge(), []);

  const verify = useMutation({
    networkMode: 'always',
    retry: false,
    gcTime: 0,
    mutationFn: async (value: string) => {
      const challenge = heldChallenge();
      if (!challenge) throw new ChallengeGone();
      await completeSignIn(await verifySecondFactor(challenge.token, value), method);
      dropChallenge();
    },
    onSuccess: () => router.replace('/'),
    onError: (error) => {
      setCode('');
      if (error instanceof ChallengeGone || (error instanceof ApiRequestError && error.problem?.code === 'mfa.challenge_invalid')) {
        dropChallenge();
        setOver(true);
        return;
      }
      const message = authMessageFor(error);
      const detail = error instanceof ApiRequestError ? error.problem?.detail : undefined;
      setFailure(message.key === 'mobile.verify.errors.generic' && detail ? detail : t(message.key, message.values));
      input.current?.focus();
    },
  });

  const send = (value: string) => {
    const parsed = parseSecondFactorCode(value);
    if (!parsed || verify.isPending || over) return;
    setFailure(undefined);
    verify.mutate(parsed.code);
  };

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[5] }}>
      <AuthHero
        title={t('secondFactor.signIn.title')}
        subtitle={recovery ? t('secondFactor.signIn.recoverySubtitle') : t('secondFactor.signIn.subtitle')}
        icon={{ ios: 'lock.shield.fill', android: 'security', web: 'security' }}
      />
      {over ? (
        <>
          <Text accessibilityRole="alert">{t('secondFactor.signIn.expired')}</Text>
          <Button label={t('secondFactor.signIn.startOver')} onPress={() => router.replace('/(auth)/sign-in')} />
        </>
      ) : (
        <>
          <SecondFactorField
            ref={input}
            value={code}
            recovery={recovery}
            onChange={setCode}
            onRecoveryChange={setRecovery}
            onComplete={(value) => {
              if (!recovery) send(value);
            }}
            error={failure}
            editable={!verify.isPending}
          />
          <Button
            label={verify.isPending ? t('secondFactor.signIn.verifying') : t('secondFactor.signIn.verify')}
            onPress={() => send(code)}
            loading={verify.isPending}
            disabled={!parseSecondFactorCode(code)}
          />
        </>
      )}
    </Screen>
  );
}
