import { router } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { memo } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useDisplayZone } from '@/lib/country/place';
import { messageTimeText } from '@/lib/messaging/time';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { counterpartOf, rowState } from '@/lib/tutor-inquiries/model';
import { AGE_LABEL, ROLE_LABEL, STATE_LABEL } from '@/lib/tutor-inquiries/labels';
import type { InquirySummary } from '@/lib/tutor-inquiries/types';
import { unreadText } from '@/lib/messaging/derive';

import { Text } from '../ui';

export function goToInquiry(id: string) {
  router.push({ pathname: '/tutor-inquiries/[inquiryId]', params: { inquiryId: id } });
}

/**
 * One row of the list. A family sees the tutor's public name; a tutor sees only the role label, the age band and the subject. The
 * API sends no preview of the last message, so the row has none. Open or closed is the API's status; whether an open one is
 * read-only for now comes with the inquiry itself.
 */
function Row({ item, now }: { item: InquirySummary; now: number }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const { locale } = usePreferences();
  const zone = useDisplayZone();
  const who = counterpartOf(item);
  const title = who.kind === 'tutor' ? (who.name ?? t('mobile.tutorInquiries.tutorFallback')) : t(ROLE_LABEL[who.role]);
  const detail = [t(AGE_LABEL[item.ageBand]), item.subjectName].filter(Boolean).join(' · ');
  const state = rowState(item);
  const unread = unreadText(item.unread);
  const when = messageTimeText(item.lastMessageAt ?? item.createdAt, now, locale, zone);

  const a11y = [
    title,
    detail,
    t(STATE_LABEL[state]),
    unread ? t('mobile.tutorInquiries.inbox.unread', { count: unread }) : null,
    when,
  ]
    .filter(Boolean)
    .join('. ');

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={a11y}
      onPress={() => goToInquiry(item.id)}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        minHeight: minTouchTarget + 16,
        padding: spacing[3],
        borderRadius: radiusRoles.card,
        backgroundColor: pressed ? colors.pressed : colors.card,
        borderWidth: 1,
        borderColor: colors.border,
      })}>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{ width: 44, height: 44, borderRadius: radiusRoles.control, backgroundColor: colors.primarySoft, alignItems: 'center', justifyContent: 'center' }}>
        <SymbolView name={{ ios: 'graduationcap.fill', android: 'school', web: 'school' }} size={22} tintColor={colors.brand} />
      </View>
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="label" numberOfLines={1} style={{ fontWeight: unread ? '700' : '500' }}>
          {title}
        </Text>
        <Text variant="caption" numberOfLines={1}>
          {detail}
        </Text>
        <Text variant="caption" tone={state === 'closed' ? 'muted' : 'primary'} numberOfLines={1}>
          {t(STATE_LABEL[state])}
        </Text>
      </View>
      <View style={{ alignItems: 'flex-end', gap: 6 }}>
        <Text variant="caption" numberOfLines={1}>
          {when}
        </Text>
        {unread ? (
          <View style={{ minWidth: 22, height: 22, borderRadius: 11, paddingHorizontal: 6, backgroundColor: colors.primary, alignItems: 'center', justifyContent: 'center' }}>
            <Text variant="caption" tone="onPrimary" style={{ fontWeight: '700' }}>
              {unread}
            </Text>
          </View>
        ) : null}
      </View>
    </Pressable>
  );
}

export const InquiryRow = memo(Row);
