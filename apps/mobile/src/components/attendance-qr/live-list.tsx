import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, Alert, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Avatar } from '@/components/avatar';
import { SectionLabel, Notice, Tag, Text } from '@/components/ui';
import { problemOf, ApiRequestError } from '@/lib/api-error';
import { sessionKey } from '@/lib/attendance-qr/keys';
import { useQrSession } from '@/lib/attendance-qr/queries';
import { removeEntry } from '@/lib/attendance-qr/requests';
import { acceptedCount, newestFirst, removeFailure, type QrSessionDetail, type QrSessionEntry } from '@/lib/attendance-qr/session-model';
import { formatClock } from '@/lib/attendance-qr/time';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Who has checked in with the code, newest first (asked for every few seconds while the screen is in front: a gap while
 * offline is not an error, the code keeps showing). A teacher can take an entry off the roll after a confirmation; the API
 * refuses (409) when somebody changed that mark since, and the entry then stays. Names and pictures are memory only.
 */
export function LiveList({ schoolId, sessionId, timeZone, active = true, canRemove = true }: { schoolId: string; sessionId: string; timeZone?: string | undefined; active?: boolean; canRemove?: boolean }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const query = useQrSession(schoolId, sessionId, active);
  const [busy, setBusy] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const entries = query.data ? newestFirst(query.data.entries) : [];
  const count = query.data ? acceptedCount(query.data.entries) : 0;

  function confirmRemove(entry: QrSessionEntry) {
    Alert.alert(t('mobile.attendanceQr.live.removeTitle', { name: entry.displayName }), t('mobile.attendanceQr.live.removeBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.attendanceQr.live.remove'), style: 'destructive', onPress: () => void remove(entry) },
    ]);
  }

  async function remove(entry: QrSessionEntry) {
    setBusy(entry.checkinId);
    setNotice(null);
    try {
      const detail: QrSessionDetail = await removeEntry(schoolId, sessionId, entry.checkinId);
      queryClient.setQueryData(sessionKey(schoolId, sessionId), detail);
    } catch (error) {
      const failure = removeFailure(error instanceof ApiRequestError ? error.status : undefined, problemOf(error)?.code);
      setNotice(failure === 'changed' ? t('mobile.attendanceQr.live.changed') : failure === 'gone' ? t('mobile.attendanceQr.live.gone') : (problemOf(error)?.detail ?? t('mobile.attendanceQr.live.removeFailed')));
      void query.refetch();
    } finally {
      setBusy(null);
    }
  }

  return (
    <View style={{ gap: spacing[2] }} accessibilityLiveRegion="polite">
      <SectionLabel label={t('mobile.attendanceQr.live.title', { count })} />
      {notice ? (
        <Notice tone="danger" accessibilityRole="alert">
          {notice}
        </Notice>
      ) : null}
      {query.isPending ? <ActivityIndicator color={colors.primary} /> : null}
      {!query.isPending && entries.length === 0 ? <Text tone="muted">{t(query.isError ? 'mobile.attendanceQr.live.unavailable' : 'mobile.attendanceQr.live.empty')}</Text> : null}
      {entries.length > 0 ? (
        <View style={{ borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card, paddingHorizontal: spacing[3] }}>
          {entries.map((entry, index) => (
            <View key={entry.checkinId} style={{ borderTopWidth: index > 0 ? 1 : 0, borderTopColor: colors.border }}>
              <EntryRow entry={entry} time={formatClock(entry.checkedInAt, locale, timeZone)} busy={busy === entry.checkinId} onRemove={canRemove ? () => confirmRemove(entry) : undefined} />
            </View>
          ))}
        </View>
      ) : null}
    </View>
  );
}

function EntryRow({ entry, time, busy, onRemove }: { entry: QrSessionEntry; time: string; busy: boolean; onRemove: (() => void) | undefined }) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const late = entry.status === 'LATE';
  const summary = [entry.displayName, late ? t('mobile.attendanceQr.live.late', { minutes: entry.minutesLate ?? 0 }) : t('mobile.attendanceQr.live.present'), time, entry.removed ? t('mobile.attendanceQr.live.removed') : null]
    .filter(Boolean)
    .join(', ');
  return (
    <View
      accessible
      accessibilityLabel={summary}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 8, opacity: entry.removed ? 0.55 : 1 }}>
      <Avatar mediaId={entry.avatar?.id} name={entry.displayName} seed={entry.personId} size={40} memoryOnly />
      <View style={{ flex: 1 }}>
        <Text variant="label" numberOfLines={1} style={entry.removed ? { textDecorationLine: 'line-through' } : undefined}>
          {entry.displayName}
        </Text>
        <Text variant="caption">{entry.removed ? t('mobile.attendanceQr.live.removed') : time}</Text>
      </View>
      {late && !entry.removed ? (
        <Tag tone="warning" label={t('mobile.attendanceQr.live.lateBadge', { minutes: entry.minutesLate ?? 0 })} />
      ) : null}
      {onRemove && !entry.removed ? (
        busy ? (
          <ActivityIndicator color={colors.primary} />
        ) : (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('mobile.attendanceQr.live.removeFor', { name: entry.displayName })}
            onPress={onRemove}
            hitSlop={8}
            style={{ minHeight: minTouchTarget, minWidth: minTouchTarget, alignItems: 'center', justifyContent: 'center' }}>
            <Text variant="label" tone="destructive">
              {t('mobile.attendanceQr.live.remove')}
            </Text>
          </Pressable>
        )
      ) : null}
    </View>
  );
}
