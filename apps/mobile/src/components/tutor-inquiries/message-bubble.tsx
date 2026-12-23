import { memo } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useDisplayZone } from '@/lib/country/place';
import { messageTimeText } from '@/lib/messaging/time';
import type { OutboxEntry } from '@/lib/messaging/outbox';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { ROLE_LABEL } from '@/lib/tutor-inquiries/labels';
import type { InquiryMessage } from '@/lib/tutor-inquiries/types';

import { Text } from '../ui';

/**
 * One message of a tutor conversation. Strictly plain text: a link in it is just letters (the API refuses links in a first message
 * and warns about them in later ones), so nothing here opens anything, no phone number or address becomes a button, and the
 * words are never selectable into a share sheet. A hidden message is a quiet line with no words. When the API marked the message
 * as looking like contact details or a payment request, its own notice sits under it for both sides.
 */
function Bubble({ message, other, noticeLanguage, now, onOpenOptions }: { message: InquiryMessage; other: string; noticeLanguage: string | undefined; now: number; onOpenOptions: (() => void) | undefined }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const { locale } = usePreferences();
  const zone = useDisplayZone();
  const hidden = message.status === 'HIDDEN' || message.body == null;
  const author = message.mine ? t('mobile.tutorInquiries.message.you') : other;
  const time = messageTimeText(message.sentAt, now, locale, zone);
  const tone = message.mine ? { bg: colors.primary, fg: colors.primaryForeground } : { bg: colors.raised, fg: colors.foreground };

  const a11yLabel = [author, hidden ? t('mobile.tutorInquiries.message.hidden') : message.body, message.safetyNotice ? message.noticeText : null, time]
    .filter(Boolean)
    .join('. ');

  const body = (
    <View
      style={{
        maxWidth: '86%',
        alignSelf: message.mine ? 'flex-end' : 'flex-start',
        gap: 4,
        padding: spacing[3],
        borderRadius: radiusRoles.card,
        backgroundColor: hidden ? 'transparent' : tone.bg,
        borderWidth: hidden ? 1 : 0,
        borderStyle: hidden ? 'dashed' : 'solid',
        borderColor: colors.border,
      }}>
      {!message.mine ? (
        <Text variant="caption" tone="primary" style={{ fontWeight: '700' }} numberOfLines={1}>
          {author}
        </Text>
      ) : null}
      {hidden ? (
        <Text tone="muted" style={{ fontStyle: 'italic' }}>
          {t('mobile.tutorInquiries.message.hidden')}
        </Text>
      ) : (
        <Text style={{ color: tone.fg }}>{message.body}</Text>
      )}
      {message.safetyNotice && message.noticeText ? (
        <View style={{ borderTopWidth: 1, borderTopColor: colors.border, paddingTop: 6 }}>
          <Text variant="caption" style={{ color: tone.fg }} {...(noticeLanguage ? { accessibilityLanguage: noticeLanguage } : {})}>
            {message.noticeText}
          </Text>
        </View>
      ) : null}
      <Text variant="caption" style={{ alignSelf: message.mine ? 'flex-end' : 'flex-start' }}>
        {time}
      </Text>
    </View>
  );

  return (
    <View style={{ paddingHorizontal: spacing[4], paddingVertical: 3 }}>
      {onOpenOptions ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={a11yLabel}
          accessibilityHint={t('mobile.tutorInquiries.message.optionsHint')}
          onPress={onOpenOptions}
          onLongPress={onOpenOptions}
          style={{ minHeight: minTouchTarget - 8 }}>
          {body}
        </Pressable>
      ) : (
        <View accessible accessibilityLabel={a11yLabel}>
          {body}
        </View>
      )}
    </View>
  );
}

export const InquiryBubble = memo(Bubble);

/** The label of the other side in a bubble: the tutor's public name to a family, "Parent" or "Learner" to a tutor. */
export function useOtherLabel(summary: { myRole: string; inquirerRole: 'PARENT' | 'LEARNER'; counterpart: { displayName?: string | undefined } }): string {
  const t = useTranslations();
  if (summary.myRole === 'TUTOR') return t(ROLE_LABEL[summary.inquirerRole]);
  return summary.counterpart.displayName ?? t('mobile.tutorInquiries.tutorFallback');
}

/**
 * A message that has not reached the server yet. It stays in the conversation (in memory only), is retried by itself with the same
 * id, and can be retried at once or deleted. The words are the person's own; the problem is the API's localized `detail`.
 */
function PendingBubble({ entry, onRetry, onDiscard }: { entry: OutboxEntry; onRetry: () => void; onDiscard: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const failed = entry.status === 'failed';
  const sending = entry.status === 'sending' || entry.status === 'queued' || entry.status === 'sent';
  const statusText = sending
    ? t('mobile.tutorInquiries.pending.sending')
    : failed
      ? entry.gaveUp || !entry.problem?.detail
        ? t('mobile.tutorInquiries.pending.failed')
        : entry.problem.detail
      : t('mobile.tutorInquiries.pending.retrying');
  return (
    <View style={{ paddingHorizontal: spacing[4], paddingVertical: 3 }}>
      <View
        style={{
          maxWidth: '86%',
          alignSelf: 'flex-end',
          gap: 6,
          padding: spacing[3],
          borderRadius: radiusRoles.card,
          backgroundColor: colors.primary,
          borderWidth: sending ? 0 : 2,
          borderColor: colors.destructive,
          opacity: sending ? 0.7 : 1,
        }}>
        <Text style={{ color: colors.primaryForeground }}>{entry.body}</Text>
        <Text variant="caption" style={{ color: colors.primaryForeground }} accessibilityLiveRegion="polite">
          {statusText}
        </Text>
        {!sending ? (
          <View style={{ flexDirection: 'row', gap: spacing[3] }}>
            <Pressable accessibilityRole="button" accessibilityLabel={t('mobile.tutorInquiries.pending.retryA11y')} onPress={onRetry} style={{ minHeight: 44, justifyContent: 'center' }}>
              <Text variant="label" tone="primary">
                {t('mobile.tutorInquiries.pending.retry')}
              </Text>
            </Pressable>
            <Pressable accessibilityRole="button" accessibilityLabel={t('mobile.tutorInquiries.pending.discardA11y')} onPress={onDiscard} style={{ minHeight: 44, justifyContent: 'center' }}>
              <Text variant="label" tone="destructive">
                {t('mobile.tutorInquiries.pending.discard')}
              </Text>
            </Pressable>
          </View>
        ) : null}
      </View>
    </View>
  );
}

export const PendingInquiryMessage = memo(PendingBubble);
