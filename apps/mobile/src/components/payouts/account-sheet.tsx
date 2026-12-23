import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { pyk } from '@/lib/payouts/keys';
import { usePayoutMethods } from '@/lib/payouts/queries';
import { addPayoutAccount } from '@/lib/payouts/requests';
import { HOLDER_MAX, HOLDER_MIN, NUMBER_FIELD_MAX, accountBody, accountNumberProblem, enabledMethods, holderProblem, numberHint, numberKeyboard } from '@/lib/payouts/rules';
import { oneShotOptions, sendThrough } from '@/lib/payouts/send';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChoiceField } from '../tutor-directory/choice-field';
import { Button, Sheet, Text, TextField } from '../ui';

import { PayoutProblem } from './parts';

/**
 * Adds a payout account: a bank or wallet of the tutor's country (the API's methods), the holder's name and the account number.
 * **The number is typed into this component's state only.** It is the mutation's variable, so the mutation is sent through
 * `sendThrough`, which resets it after a success and after a failure (the mutation cache never holds the number or an error that
 * could echo it), the call is `networkMode: 'always'` (offline it fails at once, it is never paused with the number), the field asks
 * the phone not to remember, suggest, autofill, spell-check or offer a copy menu for it, screenshots and recordings are blocked
 * while the sheet is open, the typed number is dropped when the app leaves the foreground, and the sheet is unmounted on close
 * (the state goes with it). It is not a secure-text field on purpose: the person must be able to check it, and the format check
 * needs to read it. It goes nowhere else: no route, storage, query key, title, toast, clipboard or log. The API seals it and the
 * phone only ever gets the last four back.
 */
export function AccountSheet({ onClose }: { onClose: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const methods = usePayoutMethods(true);
  const [methodCode, setMethodCode] = useState('');
  const [holder, setHolder] = useState('');
  const [number, setNumber] = useState('');
  const [submitted, setSubmitted] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const add = useMutation(oneShotOptions(addPayoutAccount));

  // What is typed does not wait in a form while the app is put away (the task switcher shows the screen).
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => {
      if (state !== 'active') setNumber('');
    });
    return () => subscription.remove();
  }, []);

  const list = enabledMethods(methods.data ?? []);
  const method = list.find((item) => item.code === methodCode);
  const hint = numberHint(method?.accountPattern);
  const holderIssue = submitted ? holderProblem(holder) : null;
  const numberIssue = submitted && method ? accountNumberProblem(number, method) : null;
  const hintText = hint.kind === 'digits' ? (hint.min === hint.max ? t('mobile.payouts.account.numberHintExact', { n: hint.min }) : t('mobile.payouts.account.numberHintRange', { min: hint.min, max: hint.max })) : t('mobile.payouts.account.numberHint');

  const send = async () => {
    setSubmitted(true);
    if (!method || add.isPending) return;
    const body = accountBody({ method, holder, number });
    if (!body) return;
    setFailure(null);
    const result = await sendThrough({ run: add.mutateAsync, reset: add.reset }, body);
    if (result.ok) {
      setNumber('');
      await client.invalidateQueries({ queryKey: pyk.accounts });
      onClose();
    } else {
      setFailure({ error: result.error });
    }
  };

  return (
    <Sheet visible avoidKeyboard title={t('mobile.payouts.account.title')} onClose={onClose}>
      <Text>{t('mobile.payouts.account.body')}</Text>
      {methods.isError ? <PayoutProblem error={methods.error} fallback={t('mobile.payouts.account.methodsFailed')} /> : null}
      <View style={{ gap: spacing[2] }}>
        <ChoiceField
          label={t('mobile.payouts.account.method')}
          noneLabel={methods.isPending ? t('mobile.payouts.account.methodsLoading') : t('mobile.payouts.account.methodChoose')}
          value={methodCode}
          options={list.map((item) => ({ value: item.code ?? '', label: item.name ?? '' }))}
          onChange={setMethodCode}
        />
        {submitted && !method ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {t('mobile.payouts.account.problem.methodRequired')}
          </Text>
        ) : null}
      </View>
      <TextField
        label={t('mobile.payouts.account.holder')}
        hint={t('mobile.payouts.account.holderHint')}
        error={holderIssue ? t(`mobile.payouts.account.problem.holder.${holderIssue}`, { min: HOLDER_MIN, max: HOLDER_MAX }) : undefined}
        value={holder}
        onChangeText={setHolder}
        autoComplete="name"
        textContentType="name"
        maxLength={HOLDER_MAX * 2}
      />
      <TextField
        label={t('mobile.payouts.account.number')}
        hint={hintText}
        error={numberIssue ? t(`mobile.payouts.account.problem.number.${numberIssue}`) : undefined}
        value={number}
        onChangeText={setNumber}
        // The number is a secret of the person: no autofill, no history, no spelling service, no suggestion, no copy or paste menu.
        autoComplete="off"
        autoCapitalize="characters"
        autoCorrect={false}
        spellCheck={false}
        importantForAutofill="no"
        textContentType="none"
        contextMenuHidden
        keyboardType={numberKeyboard(method)}
        maxLength={NUMBER_FIELD_MAX * 2}
      />
      {failure ? <PayoutProblem error={failure.error} fallback={t('mobile.payouts.account.failed')} /> : null}
      <Button label={t('mobile.payouts.account.submit')} loading={add.isPending} disabled={add.isPending} onPress={() => void send()} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
