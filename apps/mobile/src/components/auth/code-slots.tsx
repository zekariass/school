import { useState, type ComponentRef, type Ref } from 'react';
import { TextInput, View, type TextInputProps } from 'react-native';

import { INPUT_FONT_SCALE_CAP } from '@/lib/a11y/font-scale';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Notice, Text } from '../ui';

export interface CodeSlotsProps extends Omit<TextInputProps, 'style' | 'value' | 'onChangeText'> {
  label: string;
  /** How many characters the code has (one box each). */
  length: number;
  value: string;
  onChangeText: (value: string) => void;
  /** Already-translated message under the boxes (a refusal, a wait, an expired code). */
  error?: string | undefined;
  /** `danger` (default) also turns the boxes red; `warning` (a rate limit) leaves them as they are. */
  errorTone?: 'danger' | 'warning';
  /** Ref of the one real input (React 19 passes `ref` as a prop). */
  ref?: Ref<ComponentRef<typeof TextInput>>;
}

/**
 * A code the person types, drawn as one box per character over ONE real input: the input fills the boxes and is invisible, so the
 * keyboard, paste, the one-time-code suggestion and screen readers all work on a single labelled field, and the boxes are only
 * the picture of it (hidden from screen readers). The code never leaves component state.
 */
export function CodeSlots({ label, length, value, onChangeText, error, errorTone = 'danger', editable = true, ref, ...props }: CodeSlotsProps) {
  const { colors, radiusRoles, borderWidths, spacing, minTouchTarget, text } = useAppTheme();
  const [focused, setFocused] = useState(false);
  useAnnounce(error);
  const red = error !== undefined && errorTone === 'danger';
  const active = focused && editable ? Math.min(value.length, length - 1) : -1;

  return (
    <View style={{ gap: spacing[2] }}>
      <View>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ flexDirection: 'row', gap: spacing[2] }}>
          {Array.from({ length }, (_, index) => {
            const mark = value[index];
            return (
              <View
                key={index}
                style={{
                  flex: 1,
                  minHeight: minTouchTarget + 16,
                  alignItems: 'center',
                  justifyContent: 'center',
                  borderRadius: radiusRoles.control,
                  borderWidth: red || index === active ? borderWidths.focus : borderWidths.control,
                  borderColor: red ? colors.destructive : index === active ? colors.ring : colors.input,
                  backgroundColor: colors.raised,
                  opacity: editable ? 1 : 0.55,
                }}>
                <Text variant="title" dense>
                  {mark ?? ''}
                </Text>
              </View>
            );
          })}
        </View>
        <TextInput
          ref={ref}
          accessibilityLabel={label}
          accessibilityState={{ disabled: !editable }}
          maxFontSizeMultiplier={INPUT_FONT_SCALE_CAP}
          selectionColor="transparent"
          caretHidden
          {...props}
          editable={editable}
          value={value}
          onChangeText={onChangeText}
          onFocus={(event) => {
            setFocused(true);
            props.onFocus?.(event);
          }}
          onBlur={(event) => {
            setFocused(false);
            props.onBlur?.(event);
          }}
          style={{ ...text('body'), position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, opacity: 0.02, color: 'transparent' }}
        />
      </View>
      {error ? (
        <Notice tone={errorTone} accessibilityRole="alert" accessibilityLiveRegion="polite">
          {error}
        </Notice>
      ) : null}
    </View>
  );
}
