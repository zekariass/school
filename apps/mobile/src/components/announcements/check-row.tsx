import { SymbolView } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** A tappable checkbox (or radio) row: a symbol and a label, state in the accessibility tree and in the symbol (not colour only). */
export function CheckRow({
  label,
  hint,
  checked,
  onToggle,
  radio = false,
  disabled = false,
}: {
  label: string;
  hint?: string | undefined;
  checked: boolean;
  onToggle: () => void;
  radio?: boolean;
  disabled?: boolean;
}) {
  const { colors, minTouchTarget, radiusRoles, spacing } = useAppTheme();
  return (
    <Pressable
      accessibilityRole={radio ? 'radio' : 'checkbox'}
      accessibilityState={{ checked, disabled }}
      accessibilityLabel={hint ? `${label}. ${hint}` : label}
      disabled={disabled}
      onPress={onToggle}
      style={({ pressed }) => ({
        minHeight: minTouchTarget + 4,
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        padding: spacing[3],
        borderRadius: radiusRoles.card,
        borderWidth: checked ? 2 : 1,
        borderColor: checked ? colors.primary : colors.border,
        backgroundColor: checked ? colors.primarySoft : pressed ? colors.pressed : colors.card,
        opacity: disabled ? 0.5 : 1,
      })}>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{
          width: 22,
          height: 22,
          borderRadius: radio ? 11 : 6,
          borderWidth: 2,
          borderColor: checked ? colors.primary : colors.borderStrong,
          backgroundColor: checked && !radio ? colors.primary : 'transparent',
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        {checked ? (
          radio ? (
            <View style={{ width: 10, height: 10, borderRadius: 5, backgroundColor: colors.primary }} />
          ) : (
            <SymbolView name={{ ios: 'checkmark', android: 'check', web: 'check' }} size={12} tintColor={colors.primaryForeground} />
          )
        ) : null}
      </View>
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="label">{label}</Text>
        {hint ? <Text variant="caption">{hint}</Text> : null}
      </View>
    </Pressable>
  );
}
