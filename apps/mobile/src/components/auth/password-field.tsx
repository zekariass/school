import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Button, TextField, type TextFieldProps } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * A password field with a "Show password" button under it. The value lives only in the screen's state: never in a route,
 * storage, the query cache or a log. The system password manager may fill or save it through `textContentType`/`autoComplete`.
 */
export function PasswordField(props: Omit<TextFieldProps, 'secureTextEntry'>) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [shown, setShown] = useState(false);
  return (
    <View style={{ gap: spacing[1] }}>
      <TextField {...props} secureTextEntry={!shown} autoCapitalize="none" autoCorrect={false} spellCheck={false} />
      <View style={{ alignSelf: 'flex-start' }}>
        <Button
          variant="ghost"
          fullWidth={false}
          label={shown ? t('auth.passwordField.hide') : t('auth.passwordField.show')}
          onPress={() => setShown((s) => !s)}
          disabled={props.editable === false}
        />
      </View>
    </View>
  );
}
