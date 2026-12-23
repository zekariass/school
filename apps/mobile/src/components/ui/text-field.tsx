import { useState, type ComponentRef, type Ref } from 'react';
import { TextInput, View, type TextInputProps } from 'react-native';

import { INPUT_FONT_SCALE_CAP } from '@/lib/a11y/font-scale';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { fieldLook } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface TextFieldProps extends TextInputProps {
  label: string;
  /** Already-translated error message. */
  error?: string | undefined;
  hint?: string | undefined;
  /** Ref of the underlying input (React 19 passes `ref` as a prop). */
  ref?: Ref<ComponentRef<typeof TextInput>>;
}

/** Label above (semibold), the raised fill with a 1.5 px control border, a 2 px ring border when focused and a 2 px danger border on error, helper or error below. 56 pt tall, radius 6. */
export function TextField({ label, error, hint, style, onFocus, onBlur, ...props }: TextFieldProps) {
  const { colors, radiusRoles, controlHeights, borderWidths, spacing, text } = useAppTheme();
  const body = text('body');
  const [focused, setFocused] = useState(false);
  useAnnounce(error);
  const look = fieldLook(error ? 'error' : focused ? 'focus' : 'rest', colors, borderWidths);

  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label">
        {label}
      </Text>
      <TextInput
        accessibilityLabel={label}
        accessibilityHint={hint}
        accessibilityState={{ disabled: props.editable === false }}
        placeholderTextColor={colors.tertiaryForeground}
        selectionColor={colors.primary}
        maxFontSizeMultiplier={INPUT_FONT_SCALE_CAP}
        {...props}
        onFocus={(event) => {
          setFocused(true);
          onFocus?.(event);
        }}
        onBlur={(event) => {
          setFocused(false);
          onBlur?.(event);
        }}
        style={[
          {
            ...body,
            color: colors.foreground,
            ...look,
            borderRadius: radiusRoles.control,
            minHeight: controlHeights.primary,
            // The border grows from 1.5 to 2 px on focus: the padding gives it back so the text does not move.
            paddingHorizontal: spacing[4] - look.borderWidth + borderWidths.control,
            paddingVertical: spacing[2],
            // TextInput centers text vertically; a taller line box clips Ethiopic ascenders.
            lineHeight: undefined,
          },
          style,
        ]}
      />
      {error ? (
        <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : hint ? (
        <Text variant="caption">{hint}</Text>
      ) : null}
    </View>
  );
}
