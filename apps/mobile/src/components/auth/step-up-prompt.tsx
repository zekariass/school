import { useMutation } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Modal } from 'react-native';
import { useTranslations } from 'use-intl';

import type { StepUpReason } from '@school/api-client';
import { parseSecondFactorCode } from '@school/validation/second-factor';

import { AuthHero } from '@/components/auth/auth-hero';
import { Button, Screen } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { authMessageFor } from '@/lib/auth/auth-problems';
import { verifySecondFactorForSession } from '@/lib/auth/auth-requests';
import { registerStepUpPrompt } from '@/lib/auth/step-up';
import { useReduceMotion } from '@/lib/use-reduce-motion';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { SecondFactorField } from './second-factor-field';

/**
 * Mounted once in the root layout (U-51): when the API refuses a call with `mfa.step_up_required` (a sensitive action needs a fresh
 * second factor) or `mfa.verification_required` (this session has not proved it yet), a full-screen sheet asks for a code of the
 * authenticator app or a recovery code, sends it to `POST /me/mfa/verify`, and the refused call is sent again. Cancelling gives the
 * refusal back to the screen. The code lives only in this component's state.
 */
export function StepUpPrompt() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const reduceMotion = useReduceMotion();
  const [request, setRequest] = useState<{ reason: StepUpReason; resolve: (proved: boolean) => void } | null>(null);
  const [code, setCode] = useState('');
  const [recovery, setRecovery] = useState(false);
  const [failure, setFailure] = useState<string>();

  useEffect(
    () =>
      registerStepUpPrompt(
        (reason) =>
          new Promise<boolean>((resolve) => {
            setCode('');
            setFailure(undefined);
            setRequest({ reason, resolve });
          }),
      ),
    [],
  );

  const finish = (proved: boolean) => {
    request?.resolve(proved);
    setRequest(null);
    setCode('');
  };

  const verify = useMutation({
    networkMode: 'always',
    retry: false,
    gcTime: 0,
    mutationFn: verifySecondFactorForSession,
    onSuccess: () => finish(true),
    onError: (error) => {
      setCode('');
      const message = authMessageFor(error);
      const detail = error instanceof ApiRequestError ? error.problem?.detail : undefined;
      setFailure(message.key === 'mobile.verify.errors.generic' && detail ? detail : t(message.key, message.values));
    },
  });

  const send = (value: string) => {
    const parsed = parseSecondFactorCode(value);
    if (!parsed || verify.isPending) return;
    setFailure(undefined);
    verify.mutate(parsed.code);
  };

  return (
    <Modal
      visible={request !== null}
      animationType={reduceMotion ? 'none' : 'slide'}
      presentationStyle="pageSheet"
      onRequestClose={() => finish(false)}
    >
      <Screen scroll edges={['top', 'bottom']} contentStyle={{ gap: spacing[4] }}>
        <AuthHero
          title={t('secondFactor.stepUp.title')}
          subtitle={request?.reason === 'verify' ? t('secondFactor.stepUp.sessionBody') : t('secondFactor.stepUp.body')}
          icon={{ ios: 'lock.shield.fill', android: 'security', web: 'security' }}
        />
        <SecondFactorField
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
          label={verify.isPending ? t('secondFactor.stepUp.confirming') : t('secondFactor.stepUp.confirm')}
          onPress={() => send(code)}
          loading={verify.isPending}
          disabled={!parseSecondFactorCode(code)}
        />
        <Button variant="ghost" label={t('common.cancel')} onPress={() => finish(false)} disabled={verify.isPending} />
      </Screen>
    </Modal>
  );
}
