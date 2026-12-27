import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { Linking, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { api } from '@/lib/api';
import { problemOf, request, unwrap } from '@/lib/api-error';
import { channelSwitch } from '@/lib/notifications/channels';
import { preferencesKey, settingsKey } from '@/lib/notifications/keys';
import { quietHoursPayload } from '@/lib/notifications/quiet-hours';
import { preferencesQuery, settingsQuery } from '@/lib/notifications/queries';
import { usePushPermission } from '@/lib/notifications/use-push';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { SettingsSection } from './account/settings-section';
import { Button, Card, DividedFrame, Notice, Text, TextField } from './ui';

/** Settings > Notifications: phone permission, which kinds reach the phone, quiet hours. */
export function NotificationSettings() {
  return (
    <>
      <PermissionCard />
      <PreferencesCard />
      <QuietHoursCard />
    </>
  );
}

function PermissionCard() {
  const t = useTranslations();
  const { permission, ask, available } = usePushPermission();
  // A build without an EAS project cannot register: say so, never offer a permission that would lead to nothing.
  if (!available) {
    return (
      <SettingsSection title={t('mobile.notifications.settings.title')}>
        <Notice tone="warning">{t('mobile.notifications.settings.pushUnavailable')}</Notice>
      </SettingsSection>
    );
  }
  return (
    <SettingsSection title={t('mobile.notifications.settings.title')}>
      {permission === 'granted' ? <Notice tone="success">{t('mobile.notifications.settings.pushOn')}</Notice> : null}
      {permission === 'undetermined' ? (
        <>
          <Text>{t('mobile.notifications.settings.pushUndetermined')}</Text>
          <Button label={t('mobile.notifications.settings.allow')} onPress={() => void ask()} />
        </>
      ) : null}
      {permission === 'denied' ? (
        <>
          <Notice tone="warning">{t('mobile.notifications.settings.pushDenied')}</Notice>
          <Button variant="secondary" label={t('mobile.notifications.settings.openSettings')} onPress={() => void Linking.openSettings()} />
        </>
      ) : null}
    </SettingsSection>
  );
}

function PreferencesCard() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const prefs = useQuery(preferencesQuery);
  const change = useMutation({
    mutationFn: async (c: { typeCode: string; channel: 'PUSH' | 'EMAIL'; enabled: boolean }) =>
      request(async () =>
        unwrap(
          await api.PUT('/api/v1/me/notification-preferences', {
            body: { changes: [{ typeCode: c.typeCode, channel: c.channel, enabled: c.enabled }] },
          }),
        ),
      ),
    onSuccess: (data) => client.setQueryData(preferencesKey, data),
    onError: () => client.invalidateQueries({ queryKey: preferencesKey }),
  });

  return (
    <SettingsSection title={t('mobile.notifications.settings.preferencesTitle')} hint={`${t('mobile.notifications.settings.preferencesHint')} ${t('mobile.notifications.settings.emailHint')}`}>
      {prefs.isError ? <Notice tone="danger">{t('mobile.notifications.settings.loadError')}</Notice> : null}
      {prefs.data?.categories.map((category) => (
        <View key={category.code} style={{ gap: spacing[2] }}>
          <Text variant="label" tone="primary">
            {category.label}
          </Text>
          <DividedFrame>
          {category.types.map((type) => {
            const push = channelSwitch(type.channels, 'PUSH');
            const email = channelSwitch(type.channels, 'EMAIL');
            if (!push) return null;
            return (
              <View key={type.code} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: 56, paddingHorizontal: spacing[4], paddingVertical: spacing[2] }}>
                <View style={{ flex: 1 }}>
                  <Text>{type.label}</Text>
                  {push.locked ? <Text variant="caption">{t('mobile.notifications.settings.locked')}</Text> : null}
                  {email?.locked ? <Text variant="caption">{t('mobile.notifications.settings.emailLocked')}</Text> : null}
                  {type.urgentOverridesPreferences ? (
                    <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 2 }}>
                      <SymbolView name={{ ios: 'lock.fill', android: 'lock', web: 'lock' }} size={14} tintColor={colors.mutedForeground} />
                      <Text variant="caption" style={{ flex: 1 }}>
                        {t('mobile.announcements.preferences.urgentLock')}
                      </Text>
                    </View>
                  ) : null}
                </View>
                <View style={{ alignItems: 'center', gap: 2 }}>
                  {email ? <Text variant="caption">{t('mobile.notifications.settings.pushShort')}</Text> : null}
                  <Switch
                    accessibilityLabel={t('mobile.notifications.settings.pushToggle', { name: type.label })}
                    value={push.enabled}
                    disabled={push.locked}
                    trackColor={{ true: colors.primary }}
                    onValueChange={(enabled) => change.mutate({ typeCode: type.code, channel: 'PUSH', enabled })}
                  />
                </View>
                {email ? (
                  <View style={{ alignItems: 'center', gap: 2 }}>
                    <Text variant="caption">{t('mobile.notifications.settings.emailShort')}</Text>
                    <Switch
                      accessibilityLabel={t('mobile.notifications.settings.emailToggle', { name: type.label })}
                      value={email.enabled}
                      disabled={email.locked}
                      trackColor={{ true: colors.primary }}
                      onValueChange={(enabled) => change.mutate({ typeCode: type.code, channel: 'EMAIL', enabled })}
                    />
                  </View>
                ) : null}
              </View>
            );
          })}
          </DividedFrame>
        </View>
      ))}
    </SettingsSection>
  );
}

function QuietHoursCard() {
  const settings = useQuery(settingsQuery);
  // The form starts from what the server has (remounted once, when it arrives).
  return (
    <QuietHoursForm
      key={settings.isSuccess ? 'loaded' : 'loading'}
      initialStart={settings.data?.quietHoursStart ?? ''}
      initialEnd={settings.data?.quietHoursEnd ?? ''}
      timezone={settings.data?.timezone ?? ''}
    />
  );
}

function QuietHoursForm({ initialStart, initialEnd, timezone }: { initialStart: string; initialEnd: string; timezone: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const [start, setStart] = useState(initialStart);
  const [end, setEnd] = useState(initialEnd);
  const [message, setMessage] = useState<{ text: string; error: boolean } | null>(null);

  const save = useMutation({
    mutationFn: async (body: { quietHoursStart?: string; quietHoursEnd?: string }) =>
      request(async () => unwrap(await api.PUT('/api/v1/me/notification-settings', { body: { ...body, digestMode: 'OFF' } }))),
    onSuccess: (data) => {
      client.setQueryData(settingsKey, data);
      setMessage({ text: t('mobile.notifications.settings.saved'), error: false });
    },
    onError: (error) =>
      setMessage({ text: problemOf(error)?.detail ?? t('mobile.notifications.settings.saveError'), error: true }),
  });

  function submit(clear: boolean) {
    if (clear) {
      setStart('');
      setEnd('');
      setMessage(null);
      save.mutate({});
      return;
    }
    const payload = quietHoursPayload({ start, end });
    if (!payload.ok) {
      setMessage({
        text: t(payload.reason === 'incomplete' ? 'mobile.notifications.settings.errorIncomplete' : 'mobile.notifications.settings.errorInvalid'),
        error: true,
      });
      return;
    }
    setMessage(null);
    save.mutate({ quietHoursStart: payload.quietHoursStart, quietHoursEnd: payload.quietHoursEnd });
  }
  return (
    <SettingsSection title={t('mobile.notifications.settings.quietTitle')}>
      <Card>
      <Text variant="callout" tone="muted">{t('mobile.notifications.settings.quietHint', { timezone })}</Text>
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <View style={{ flex: 1 }}>
          <TextField
            label={t('mobile.notifications.settings.startLabel')}
            value={start}
            onChangeText={setStart}
            placeholder="22:00"
            keyboardType="numbers-and-punctuation"
            maxLength={5}
          />
        </View>
        <View style={{ flex: 1 }}>
          <TextField
            label={t('mobile.notifications.settings.endLabel')}
            value={end}
            onChangeText={setEnd}
            placeholder="06:00"
            keyboardType="numbers-and-punctuation"
            maxLength={5}
          />
        </View>
      </View>
      {message ? (
        <Notice tone={message.error ? 'danger' : 'success'} accessibilityLiveRegion="polite">
          {message.text}
        </Notice>
      ) : null}
      <Button label={t('mobile.notifications.settings.save')} loading={save.isPending} onPress={() => submit(false)} />
      <Button variant="secondary" label={t('mobile.notifications.settings.clear')} disabled={save.isPending} onPress={() => submit(true)} />
      </Card>
    </SettingsSection>
  );
}
