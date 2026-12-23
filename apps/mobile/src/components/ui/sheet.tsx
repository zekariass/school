import { SymbolView } from 'expo-symbols';
import type { ReactNode } from 'react';
import { KeyboardAvoidingView, Modal, Platform, Pressable, ScrollView, View, useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { SCRIM_OPACITY } from '@/lib/theme/controls';
import { useReduceMotion } from '@/lib/use-reduce-motion';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface SheetProps {
  visible: boolean;
  onClose: () => void;
  /** Heading of the sheet (also its accessible name). */
  title?: string;
  /** Language of the title when it is not the app's (a published text of the API): read in that language by a screen reader. */
  titleLanguage?: string;
  /** The sheet holds text fields near its bottom: on iOS it moves above the keyboard. */
  avoidKeyboard?: boolean;
  /**
   * Content fixed under the scrolling body (the main action and its secondary one): it stays in view however long the sheet is
   * and moves above the keyboard with the sheet when `avoidKeyboard` is set.
   */
  footer?: ReactNode;
  children: ReactNode;
}

/**
 * A bottom sheet: a 60 % black scrim, a surface with radius 12, a grabber, and (with a title) the heading beside a 44 pt close
 * button on the raised fill. It slides up (or fades with "reduce motion") and closes with the scrim, the system back gesture or the
 * close button. Content scrolls when it is taller than 85% of the screen.
 */
export function Sheet({ visible, onClose, title, titleLanguage, avoidKeyboard = false, footer, children }: SheetProps) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const insets = useSafeAreaInsets();
  const { height } = useWindowDimensions();
  const reduceMotion = useReduceMotion();

  return (
    <Modal
      visible={visible}
      transparent
      animationType={reduceMotion ? 'fade' : 'slide'}
      onRequestClose={onClose}
      supportedOrientations={['portrait', 'landscape']}>
      <KeyboardAvoidingView enabled={avoidKeyboard} behavior={Platform.OS === 'ios' ? 'padding' : undefined} style={{ flex: 1, justifyContent: 'flex-end' }}>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t('common.cancel')}
          onPress={onClose}
          style={{ ...absoluteFill, backgroundColor: colors.scrim, opacity: SCRIM_OPACITY }}
        />
        <View
          accessibilityViewIsModal
          style={{
            maxHeight: height * 0.85,
            flexShrink: avoidKeyboard || footer ? 1 : undefined,
            backgroundColor: colors.card,
            borderTopLeftRadius: radiusRoles.sheet,
            borderTopRightRadius: radiusRoles.sheet,
            paddingTop: spacing[3],
            paddingBottom: Math.max(insets.bottom, spacing[4]),
          }}>
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{ alignSelf: 'center', width: 36, height: 4, borderRadius: 2, backgroundColor: colors.borderStrong, marginBottom: spacing[3] }}
          />
          <ScrollView
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ paddingHorizontal: spacing[5], paddingBottom: spacing[3], gap: spacing[4] }}>
            {title ? (
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
                <Text variant="title2" style={{ flex: 1 }} {...(titleLanguage ? { accessibilityLanguage: titleLanguage } : {})}>
                  {title}
                </Text>
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={t('common.close')}
                  onPress={onClose}
                  style={({ pressed }) => ({
                    width: minTouchTarget,
                    height: minTouchTarget,
                    borderRadius: radiusRoles.control,
                    alignItems: 'center',
                    justifyContent: 'center',
                    backgroundColor: pressed ? colors.pressed : colors.raised,
                  })}>
                  <SymbolView name={{ ios: 'xmark', android: 'close', web: 'close' }} size={18} tintColor={colors.foreground} />
                </Pressable>
              </View>
            ) : null}
            {children}
          </ScrollView>
          {footer ? (
            <View style={{ paddingHorizontal: spacing[5], paddingTop: spacing[3], gap: spacing[2], borderTopWidth: 1, borderTopColor: colors.border }}>{footer}</View>
          ) : null}
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

const absoluteFill = { position: 'absolute', top: 0, left: 0, right: 0, bottom: 0 } as const;
