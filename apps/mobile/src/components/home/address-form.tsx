import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { addressSaveOptions, dropsAddressIn, saveAddressThrough } from '@/lib/home/address';
import { hk } from '@/lib/home/keys';
import { putAddress } from '@/lib/home/requests';
import { ADDRESS_MAX, ADDRESS_MIN, addressProblem, addressToSend } from '@/lib/home/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text, TextField } from '../ui';

import { InlineProblem } from './parts';

/**
 * "Give your address": shown after the tutor accepted. Plain text of 5 to 300 characters, sent once to `PUT .../address`. What is
 * typed lives in this component's state and is dropped at once after a success. The send goes through a mutation of
 * `addressSaveOptions` that is **reset after every outcome** (`saveAddressThrough`): the typed address is the mutation's variable,
 * and neither it nor the error may stay in the mutation cache while the form is still on the screen. The form keeps only "saved" and
 * the error to show. Nothing about it is stored, logged, put in a route or announced.
 */
export function AddressForm({ requestId, given }: { requestId: string; given: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const [text, setText] = useState('');
  const [shown, setShown] = useState(false);
  const [outcome, setOutcome] = useState<{ kind: 'saved' } | { kind: 'failed'; error: unknown } | null>(null);
  const save = useMutation(addressSaveOptions((address: string) => putAddress(requestId, address)));
  const problem = shown ? addressProblem(text) : null;

  // What is typed does not wait in a form while the app is put away (the task switcher shows the screen): it is the family's own text,
  // and typing it again is the price of leaving.
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => {
      if (dropsAddressIn(state)) {
        setText('');
        setShown(false);
      }
    });
    return () => subscription.remove();
  }, []);

  const send = async () => {
    const address = addressToSend(text);
    setShown(true);
    if (!address || save.isPending) return;
    const result = await saveAddressThrough({ run: save.mutateAsync, reset: save.reset }, address);
    if (result.ok) {
      // The typed text is dropped at once; the form keeps only that it was saved.
      setText('');
      setShown(false);
      setOutcome({ kind: 'saved' });
      await client.invalidateQueries({ queryKey: hk.family });
    } else {
      setOutcome({ kind: 'failed', error: result.error });
    }
  };

  return (
    <Card>
      <Text variant="heading">{t(given ? 'mobile.home.address.formTitleChange' : 'mobile.home.address.formTitle')}</Text>
      <Text>{t('mobile.home.address.formBody')}</Text>
      <View style={{ gap: spacing[2] }}>
        <TextField
          label={t('mobile.home.address.field')}
          hint={t('mobile.home.address.fieldHint', { min: ADDRESS_MIN, max: ADDRESS_MAX })}
          value={text}
          onChangeText={(value) => {
            setText(value);
            setOutcome(null);
          }}
          multiline
          autoComplete="off"
          autoCorrect={false}
          importantForAutofill="no"
          textContentType="none"
          maxLength={ADDRESS_MAX + 50}
          error={problem ? t(`mobile.home.address.problem.${problem}`, { min: ADDRESS_MIN, max: ADDRESS_MAX }) : undefined}
          style={{ minHeight: 96, textAlignVertical: 'top', paddingTop: spacing[2] }}
        />
      </View>
      {outcome?.kind === 'failed' ? <InlineProblem error={outcome.error} fallback={t('mobile.home.address.saveFailed')} /> : null}
      {outcome?.kind === 'saved' ? (
        <Text accessibilityRole="alert" accessibilityLiveRegion="polite" tone="primary">
          {t('mobile.home.address.saved')}
        </Text>
      ) : null}
      <Button label={save.isPending ? t('mobile.home.address.sending') : t(given ? 'mobile.home.address.change' : 'mobile.home.address.send')} disabled={save.isPending} loading={save.isPending} onPress={() => void send()} />
    </Card>
  );
}
