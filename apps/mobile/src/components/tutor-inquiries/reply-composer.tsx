import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { Pressable, TextInput, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { INPUT_FONT_SCALE_CAP } from '@/lib/a11y/font-scale';
import { sendable } from '@/lib/tutor-inquiries/model';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { REPLY_MAX_CHARS } from '@/lib/tutor-inquiries/types';

import { Text } from '../ui';

/**
 * The composer of a tutor conversation: plain text only (no photo, no reply-to, no schedule: the API has none of them here). The
 * draft lives in this component's state and nothing is saved if the screen closes. It is on screen only while the API says the
 * person may post (`canPost`).
 */
export function ReplyComposer({ onSend }: { onSend: (body: string) => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget, text: textStyle } = useAppTheme();
  const [text, setText] = useState('');
  const canSend = sendable(text, REPLY_MAX_CHARS);
  const nearLimit = text.length > REPLY_MAX_CHARS * 0.85;

  function send() {
    if (!canSend) return;
    onSend(text.trim());
    setText('');
  }

  return (
    <View style={{ borderTopWidth: 1, borderTopColor: colors.border, backgroundColor: colors.background, padding: spacing[3], gap: spacing[2] }}>
      <View style={{ flexDirection: 'row', alignItems: 'flex-end', gap: spacing[2] }}>
        <TextInput
          accessibilityLabel={t('mobile.tutorInquiries.composer.placeholder')}
          placeholder={t('mobile.tutorInquiries.composer.placeholder')}
          placeholderTextColor={colors.mutedForeground}
          selectionColor={colors.primary}
          maxFontSizeMultiplier={INPUT_FONT_SCALE_CAP}
          value={text}
          onChangeText={setText}
          multiline
          autoCapitalize="sentences"
          // The conversation is plain text: nothing the keyboard offers (links, data detectors) is turned into anything else.
          dataDetectorTypes="none"
          style={{
            flex: 1,
            minHeight: minTouchTarget + 4,
            maxHeight: 132,
            color: colors.foreground,
            backgroundColor: colors.raised,
            borderColor: colors.input,
            borderWidth: 1.5,
            borderRadius: radiusRoles.control,
            paddingHorizontal: spacing[3],
            paddingTop: 12,
            paddingBottom: 12,
            fontSize: 16,
            fontFamily: textStyle('body').fontFamily,
          }}
        />
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t('mobile.tutorInquiries.composer.send')}
          accessibilityState={{ disabled: !canSend }}
          disabled={!canSend}
          onPress={send}
          style={{
            width: minTouchTarget + 4,
            height: minTouchTarget + 4,
            borderRadius: radiusRoles.control,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: colors.primary,
            opacity: canSend ? 1 : 0.45,
          }}>
          <SymbolView name={{ ios: 'arrow.up', android: 'send', web: 'send' }} size={22} tintColor={colors.primaryForeground} />
        </Pressable>
      </View>
      {nearLimit ? (
        <Text variant="caption" tone={text.length > REPLY_MAX_CHARS ? 'destructive' : 'muted'} style={{ textAlign: 'right' }} accessibilityLiveRegion="polite">
          {t('mobile.tutorInquiries.composer.count', { count: text.length, max: REPLY_MAX_CHARS })}
        </Text>
      ) : null}
    </View>
  );
}
