import { SymbolView } from 'expo-symbols';
import { Pressable, StyleSheet } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { FAB_MARGIN, FAB_SIZE } from '@/lib/theme/layout';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The round "+" of a screen: bottom-right above the tab bar and the home indicator. It floats over the screen, so the list
 * behind it leaves `FAB_CLEARANCE` of room at its end. Shown only where the caller may add something.
 */
export function Fab({ label, onPress }: { label: string; onPress: () => void }) {
  const { colors } = useAppTheme();
  return (
    <SafeAreaView edges={['bottom']} pointerEvents="box-none" style={[StyleSheet.absoluteFill, { alignItems: 'flex-end', justifyContent: 'flex-end' }]}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={label}
        onPress={onPress}
        style={({ pressed }) => ({
          width: FAB_SIZE,
          height: FAB_SIZE,
          margin: FAB_MARGIN,
          borderRadius: FAB_SIZE / 2,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: pressed ? colors.primaryPressed : colors.primary,
          boxShadow: '0px 4px 12px rgba(0, 0, 0, 0.25)',
        })}>
        <SymbolView name={{ ios: 'plus', android: 'add', web: 'add' }} size={28} tintColor={colors.primaryForeground} />
      </Pressable>
    </SafeAreaView>
  );
}
