import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { isDraftNotice } from '@/lib/tutor-inquiries/model';
import { useAppTheme } from '@/lib/theme/theme-provider';
import type { InquiryNotice } from '@/lib/tutor-inquiries/types';

import { Sheet, Text } from '../ui';

/**
 * The safety notice at the top of the conversation, for both sides: the API's own title and text (a published policy text of the
 * country; the phone writes none). It stays on screen as one line and opens in full in a sheet.
 */
export function NoticeBar({ notice }: { notice: InquiryNotice }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(false);
  return (
    <>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={[notice.title, isDraftNotice(notice) ? t('mobile.tutorInquiries.notice.draft') : null, notice.content, t('mobile.tutorInquiries.notice.read')].filter(Boolean).join('. ')}
        accessibilityLanguage={notice.languageCode}
        onPress={() => setOpen(true)}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: spacing[3],
          minHeight: minTouchTarget,
          padding: spacing[3],
          marginHorizontal: spacing[4],
          marginTop: spacing[2],
          borderRadius: radii.xl,
          backgroundColor: colors.card,
          borderWidth: 1,
          borderColor: colors.primary,
        }}>
        <SymbolView name={{ ios: 'shield.fill', android: 'shield', web: 'shield' }} size={20} tintColor={colors.primary} />
        <View style={{ flex: 1 }}>
          <Text variant="label" numberOfLines={2} accessibilityLanguage={notice.languageCode}>
            {notice.title}
          </Text>
          {isDraftNotice(notice) ? (
            <Text variant="caption" tone="destructive">
              {t('mobile.tutorInquiries.notice.draft')}
            </Text>
          ) : null}
          <Text variant="caption" numberOfLines={3} accessibilityLanguage={notice.languageCode}>
            {notice.content}
          </Text>
          <Text variant="caption" tone="primary">
            {t('mobile.tutorInquiries.notice.read')}
          </Text>
        </View>
      </Pressable>
      {open ? (
        <Sheet visible title={notice.title} titleLanguage={notice.languageCode} onClose={() => setOpen(false)}>
          {isDraftNotice(notice) ? <Text tone="destructive">{t('mobile.tutorInquiries.notice.draft')}</Text> : null}
          <Text accessibilityLanguage={notice.languageCode}>{notice.content}</Text>
        </Sheet>
      ) : null}
    </>
  );
}
