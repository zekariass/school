import { ActivityIndicator, Pressable, StyleSheet, type PressableProps } from 'react-native';

import { buttonLook, buttonPaddingX, buttonSideSlop, hitSlopFor, type ButtonSize, type ButtonVariant } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface ButtonProps extends Omit<PressableProps, 'children' | 'style'> {
  label: string;
  variant?: ButtonVariant;
  /** Large (56, the main action; the default), Medium (48) or Dense (40, with the touch area kept at 44). */
  size?: ButtonSize;
  loading?: boolean;
  /** Stretch to the container width (default) or hug the label. */
  fullWidth?: boolean;
}

/**
 * A capsule with a bold rounded label that wraps (the button grows with it, never clips it). Primary is the solid brand colour,
 * Secondary the pale brand tint with brand text, Ghost (tertiary) only text in the brand text colour, Destructive soft red with a red border.
 */
export function Button({
  label,
  variant = 'primary',
  size = 'large',
  loading = false,
  fullWidth = true,
  disabled,
  accessibilityLabel,
  ...props
}: ButtonProps) {
  const { colors, radiusRoles, controlHeights, borderWidths, minTouchTarget } = useAppTheme();
  const inactive = disabled || loading;
  const look = buttonLook(variant, colors, borderWidths.control);
  const height = size === 'large' ? controlHeights.primary : size === 'medium' ? controlHeights.default : controlHeights.dense;

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? label}
      accessibilityState={{ disabled: !!inactive, busy: loading }}
      disabled={inactive}
      hitSlop={{ top: hitSlopFor(height, minTouchTarget), bottom: hitSlopFor(height, minTouchTarget), left: buttonSideSlop(variant, fullWidth), right: buttonSideSlop(variant, fullWidth) }}
      {...props}
      style={({ pressed }) => [
        styles.base,
        {
          minHeight: height,
          paddingHorizontal: buttonPaddingX(variant, fullWidth),
          borderRadius: radiusRoles.button,
          backgroundColor: pressed ? look.pressed : look.background,
          borderColor: look.border,
          borderWidth: look.borderWidth,
          opacity: inactive ? 0.55 : 1,
          alignSelf: fullWidth ? 'stretch' : 'flex-start',
        },
      ]}>
      {loading ? <ActivityIndicator color={look.foreground} /> : null}
      <Text variant="button" style={{ color: look.foreground, textAlign: 'center', flexShrink: 1 }}>
        {label}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  base: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    paddingVertical: 10,
  },
});
