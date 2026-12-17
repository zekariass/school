import { type ComponentRef, type Ref } from 'react';
import { TextInput, View } from 'react-native';
import { useTranslations } from 'use-intl';

import {
  RECOVERY_CODE_LENGTH,
  TOTP_CODE_LENGTH,
  normalizeRecoveryCode,
  normalizeTotpCode,
} from '@school/validation/second-factor';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button } from '../ui';
import { CodeSlots } from './code-slots';

/**
 * The second factor as the person types it (U-51): six digits of the authenticator app, or a recovery code (ten characters) after
 * "Use a recovery code instead". One real input under `CodeSlots`; the value lives in the caller's state only.
 */
export function SecondFactorField({
  value,
  recovery,
  onChange,
  onRecoveryChange,
  onComplete,
  error,
  editable = true,
  ref,
}: {
  value: string;
  recovery: boolean;
  onChange: (value: string) => void;
  onRecoveryChange: (recovery: boolean) => void;
  onComplete?: (value: string) => void;
  error?: string | undefined;
  editable?: boolean;
  ref?: Ref<ComponentRef<typeof TextInput>>;
}) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const length = recovery ? RECOVERY_CODE_LENGTH : TOTP_CODE_LENGTH;
  return (
    <View style={{ gap: spacing[2] }}>
      <CodeSlots
        ref={ref}
        label={recovery ? t('secondFactor.signIn.recoveryLabel') : t('secondFactor.signIn.codeLabel')}
        length={length}
        value={value}
        error={error}
        onChangeText={(raw) => {
          const next = recovery ? normalizeRecoveryCode(raw) : normalizeTotpCode(raw);
          onChange(next);
          if (next.length === length) onComplete?.(next);
        }}
        keyboardType={recovery ? 'default' : 'number-pad'}
        autoCapitalize="none"
        autoCorrect={false}
        textContentType="oneTimeCode"
        autoComplete={recovery ? 'off' : 'one-time-code'}
        maxLength={length + 2}
        editable={editable}
        autoFocus
      />
      <Button
        variant="ghost"
        label={recovery ? t('secondFactor.signIn.useApp') : t('secondFactor.signIn.useRecovery')}
        onPress={() => {
          onChange('');
          onRecoveryChange(!recovery);
        }}
        disabled={!editable}
      />
    </View>
  );
}
