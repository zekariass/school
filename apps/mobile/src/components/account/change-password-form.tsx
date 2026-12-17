import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { PASSWORD_MAX, PASSWORD_MIN } from '@school/validation/constants';
import {
  checkPasswordChange,
  hasPasswordErrors,
  passwordProblemField,
  type PasswordChangeErrors,
  type PasswordField as Field,
} from '@school/validation/password';

import { PasswordField } from '@/components/auth/password-field';
import { ProblemBanner } from '@/components/problem-banner';
import { Button } from '@/components/ui';
import { problemOf } from '@/lib/api-error';
import { changeMyPassword } from '@/lib/auth/auth-requests';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Sets a first password or changes the current one (`PUT /me/password`); the API signs the person's other devices out and keeps
 * this session. The passwords live only in this form's state (never a route, storage, the query cache, a log or the outbox: it
 * needs a connection). Local checks mirror the API's minimum; the API decides the rest and its sentence is shown beside the
 * field it concerns.
 */
export function ChangePasswordForm({
  hasPassword,
  submitLabel,
  onDone,
}: {
  /** `GET /me.hasPassword`: without one, no current password is asked. */
  hasPassword: boolean;
  submitLabel: string;
  onDone: () => void;
}) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { signOut } = useSession();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [local, setLocal] = useState<PasswordChangeErrors>({});

  const change = useMutation({
    networkMode: 'always',
    retry: false,
    gcTime: 0,
    mutationFn: () => changeMyPassword(next, hasPassword ? current : undefined),
    onSuccess: () => {
      setCurrent('');
      setNext('');
      setConfirm('');
      onDone();
    },
  });

  const problem = problemOf(change.error);
  const problemField = passwordProblemField(problem?.code);
  const problemText = change.isError ? (problem?.detail ?? problem?.title ?? t('account.password.failed')) : undefined;

  function submit() {
    if (change.isPending) return;
    const errors = checkPasswordChange({ current, next, confirm, needsCurrent: hasPassword });
    setLocal(errors);
    if (!hasPasswordErrors(errors)) change.mutate();
  }

  function errorOf(field: Field): string | undefined {
    const reason = local[field];
    if (reason) return t(`account.password.errors.${reason}`, { min: PASSWORD_MIN });
    return problemField === field ? problemText : undefined;
  }

  function edited() {
    if (!change.isIdle) change.reset();
  }

  return (
    <View style={{ gap: spacing[4] }}>
      {hasPassword ? (
        <PasswordField
          label={t('account.password.current')}
          error={errorOf('current')}
          value={current}
          onChangeText={(value) => {
            setCurrent(value);
            edited();
          }}
          textContentType="password"
          autoComplete="current-password"
          maxLength={PASSWORD_MAX}
          editable={!change.isPending}
        />
      ) : null}
      <PasswordField
        label={t('account.password.new')}
        hint={t('account.password.rules', { min: PASSWORD_MIN })}
        error={errorOf('next')}
        value={next}
        onChangeText={(value) => {
          setNext(value);
          edited();
        }}
        textContentType="newPassword"
        autoComplete="new-password"
        maxLength={PASSWORD_MAX}
        editable={!change.isPending}
      />
      <PasswordField
        label={t('account.password.confirm')}
        error={errorOf('confirm')}
        value={confirm}
        onChangeText={(value) => {
          setConfirm(value);
          edited();
        }}
        textContentType="newPassword"
        autoComplete="new-password"
        maxLength={PASSWORD_MAX}
        returnKeyType="done"
        onSubmitEditing={submit}
        editable={!change.isPending}
      />

      {change.isError && !problemField ? (
        <ProblemBanner error={change.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('account.password.failed')} />
      ) : null}
      {problem?.code === 'auth.reauthentication_required' ? (
        <Button variant="secondary" label={t('account.password.signInAgain')} onPress={() => void signOut()} />
      ) : null}

      <Button label={submitLabel} onPress={submit} loading={change.isPending} />
    </View>
  );
}
