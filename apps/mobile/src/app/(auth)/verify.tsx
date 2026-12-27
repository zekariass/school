import { useMutation } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useRef, useState, type ComponentRef } from 'react';
import { TextInput, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { CodeSlots } from '@/components/auth/code-slots';
import { ScreenBand } from '@/components/band';
import { Button, Notice, Screen, Text } from '@/components/ui';
import { authMessageFor, retryAfterOf, type AuthMessage } from '@/lib/auth/auth-problems';
import { destinationFromParams, resendCode, verifyCode } from '@/lib/auth/otp-destination';
import { holdChallenge } from '@/lib/auth/second-factor';
import {
  DEFAULT_CODE_LENGTH,
  RESEND_COOLDOWN_SECONDS,
  formatCountdown,
  intParam,
  nowMs,
  sanitizeCode,
  secondsLeft,
} from '@/lib/auth/otp-timer';
import { useNow } from '@/lib/auth/use-now';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

const DEFAULT_EXPIRES_IN = 300;

interface Failure {
  message: AuthMessage;
  /** Rate limit: the instant the user may try again. */
  until?: number;
}

export default function VerifyScreen() {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const { completeSignIn } = useSession();
  const params = useLocalSearchParams<{ phone?: string; email?: string; codeLength?: string; expiresIn?: string; sentAt?: string }>();
  const destination = destinationFromParams(params);
  const byEmail = destination.email !== undefined;
  const sentAt = intParam(params.sentAt, nowMs());

  const [codeLength, setCodeLength] = useState(() => intParam(params.codeLength, DEFAULT_CODE_LENGTH));
  const [expiresAt, setExpiresAt] = useState(() => sentAt + intParam(params.expiresIn, DEFAULT_EXPIRES_IN) * 1000);
  const [resendAt, setResendAt] = useState(() => sentAt + RESEND_COOLDOWN_SECONDS * 1000);
  const [code, setCode] = useState('');
  const [failure, setFailure] = useState<Failure>();
  const [resent, setResent] = useState(false);
  const input = useRef<ComponentRef<typeof TextInput>>(null);
  const now = useNow();

  const expired = secondsLeft(expiresAt, now) === 0;
  const blockedFor = failure?.until ? secondsLeft(failure.until, now) : 0;
  const resendIn = Math.max(secondsLeft(resendAt, now), blockedFor);

  const verify = useMutation({
    networkMode: 'always',
    retry: false,
    mutationFn: async (value: string): Promise<'signedIn' | 'secondFactor'> => {
      const outcome = await verifyCode(destination, value);
      // U-51: an account with a second factor is asked for it first; the challenge stays in memory only.
      if (outcome.kind === 'secondFactor') {
        holdChallenge(outcome.challengeToken, outcome.expiresIn);
        return 'secondFactor';
      }
      await completeSignIn(outcome.tokens);
      return 'signedIn';
    },
    onSuccess: (result) => {
      if (result === 'secondFactor') router.replace({ pathname: '/second-factor', params: { via: 'otp' } });
      else router.replace('/');
    },
    onError: (error) => {
      const retryAfter = retryAfterOf(error);
      setFailure({ message: authMessageFor(error), ...(retryAfter ? { until: nowMs() + retryAfter * 1000 } : {}) });
      setCode('');
      input.current?.focus();
    },
  });

  const resend = useMutation({
    networkMode: 'always',
    retry: false,
    mutationFn: () => resendCode(destination),
    onSuccess: (challenge) => {
      const sent = nowMs();
      setCodeLength(challenge.codeLength);
      setExpiresAt(sent + challenge.expiresIn * 1000);
      setResendAt(sent + RESEND_COOLDOWN_SECONDS * 1000);
      setCode('');
      setFailure(undefined);
      setResent(true);
      input.current?.focus();
    },
    onError: (error) => {
      const retryAfter = retryAfterOf(error);
      setFailure({ message: authMessageFor(error), ...(retryAfter ? { until: nowMs() + retryAfter * 1000 } : {}) });
    },
  });

  const busy = verify.isPending || resend.isPending;

  function submit(value: string) {
    if (value.length !== codeLength || busy || expired || blockedFor > 0) return;
    setFailure(undefined);
    setResent(false);
    verify.mutate(value);
  }

  function onChange(raw: string) {
    const next = sanitizeCode(raw, codeLength);
    setCode(next);
    if (failure && !failure.until) setFailure(undefined);
    if (next.length === codeLength) submit(next);
  }


  const failureText =
    failure && (!failure.until || blockedFor > 0)
      ? failure.until
        ? t(failure.message.key, { seconds: blockedFor })
        : t(failure.message.key, failure.message.values)
      : undefined;

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[5] }}>
      <View style={{ gap: spacing[4] }}>
        <ScreenBand title={t('mobile.verify.title')} />
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{ width: 40, height: 40, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft }}>
            <SymbolView
              name={byEmail ? { ios: 'envelope.fill', android: 'mail', web: 'mail' } : { ios: 'message.fill', android: 'sms', web: 'sms' }}
              size={22}
              tintColor={colors.brand}
            />
          </View>
          <Text variant="callout" tone="muted" style={{ flex: 1 }}>
            {t('auth.enterCode', { length: codeLength, destination: destination.email ?? destination.phone })}
          </Text>
        </View>
      </View>

      {resent ? (
        <Notice tone="success" accessibilityLiveRegion="polite">
          {t('mobile.verify.resent')}
        </Notice>
      ) : null}

      <CodeSlots
        ref={input}
        label={t('mobile.verify.codeLabel')}
        length={codeLength}
        error={failureText ?? (expired ? t('mobile.verify.expired') : undefined)}
        errorTone={failure?.until ? 'warning' : 'danger'}
        value={code}
        onChangeText={onChange}
        keyboardType="number-pad"
        textContentType="oneTimeCode"
        autoComplete={byEmail ? 'one-time-code' : 'sms-otp'}
        autoCorrect={false}
        autoFocus
        maxLength={codeLength + 4}
        returnKeyType="go"
        onSubmitEditing={() => submit(code)}
        editable={!busy}
      />

      {expired ? null : (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }} accessibilityLiveRegion="polite">
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <SymbolView name={{ ios: 'clock', android: 'schedule', web: 'schedule' }} size={14} tintColor={colors.mutedForeground} />
          </View>
          <Text variant="caption">{t('mobile.verify.expiresIn', { time: formatCountdown(secondsLeft(expiresAt, now)) })}</Text>
        </View>
      )}

      <View style={{ gap: spacing[3] }}>
        <Button
          label={t('auth.signIn')}
          onPress={() => submit(code)}
          loading={verify.isPending}
          disabled={code.length !== codeLength || expired || blockedFor > 0 || resend.isPending}
        />
        <Button
          variant="secondary"
          label={resendIn > 0 ? t('mobile.verify.resendIn', { seconds: resendIn }) : t('mobile.verify.resend')}
          onPress={() => resend.mutate()}
          loading={resend.isPending}
          disabled={resendIn > 0 || verify.isPending}
        />
        <Button fullWidth={false} variant="ghost" label={byEmail ? t('auth.changeEmail') : t('mobile.verify.changeNumber')} onPress={() => router.back()} disabled={busy} />
      </View>
    </Screen>
  );
}
