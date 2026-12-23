import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { failureText, STAGE_LABEL } from '@/lib/assignments/labels';
import { handInOutbox } from '@/lib/assignments/runtime';
import type { HandInEntry } from '@/lib/assignments/outbox';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text } from '../ui';

/**
 * A hand-in that is on its way or did not arrive. It lives in the app's memory only (never on the phone's disk): it is sent when
 * there is a connection, again with the same id so nothing is made twice, and lost if the app is closed first, which the card
 * says. A refusal of the school (the deadline passed, the work was closed) is shown in the API's own words, and the child may
 * change the work and try again.
 */
export function OutboxCard({ entry, onEdit }: { entry: HandInEntry; onEdit: (entry: HandInEntry) => void }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const working = entry.status === 'queued' || entry.status === 'sending';

  function giveUp() {
    Alert.alert(t('mobile.assignments.outbox.giveUpTitle'), t('mobile.assignments.outbox.giveUpBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.assignments.outbox.giveUp'), style: 'destructive', onPress: () => handInOutbox.discard(entry.clientOpId) },
    ]);
  }

  if (entry.status === 'sent') {
    return (
      <Card accessibilityRole="alert" accessibilityLiveRegion="polite">
        <Text variant="label" tone="primary">
          {t('mobile.assignments.outbox.sent')}
        </Text>
      </Card>
    );
  }

  const failure = entry.status === 'failed' && !entry.gaveUp ? failureText(entry.problem) : null;

  return (
    <Card accessibilityLiveRegion="polite" style={{ borderWidth: 1.5, borderColor: failure ? colors.destructive : working ? colors.border : colors.warning }}>
      {working ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
          <ActivityIndicator color={colors.primary} />
          <Text variant="label">{t(entry.stage ? STAGE_LABEL[entry.stage] : 'mobile.assignments.outbox.sending')}</Text>
        </View>
      ) : failure ? (
        <>
          <Text variant="heading">{t('mobile.assignments.outbox.failedTitle')}</Text>
          <Text accessibilityRole="alert">{failure.kind === 'detail' ? failure.text : t(failure.key)}</Text>
        </>
      ) : entry.status === 'failed' ? (
        <>
          <Text variant="heading">{t('mobile.assignments.outbox.gaveUpTitle')}</Text>
          <Text>{t('mobile.assignments.outbox.gaveUpBody')}</Text>
        </>
      ) : (
        <>
          <Text variant="heading">{t('mobile.assignments.outbox.waitingTitle')}</Text>
          <Text>{t('mobile.assignments.outbox.waitingBody')}</Text>
        </>
      )}
      <Text variant="caption">{t('mobile.assignments.outbox.memoryNote')}</Text>
      {!working ? (
        <View style={{ flexDirection: 'row', gap: spacing[2] }}>
          {failure ? (
            <View style={{ flex: 1 }}>
              <Button size="medium" label={t('mobile.assignments.outbox.change')} onPress={() => onEdit(entry)} />
            </View>
          ) : (
            <View style={{ flex: 1 }}>
              <Button size="medium" label={t('mobile.assignments.outbox.sendNow')} onPress={() => handInOutbox.retryNow(entry.clientOpId)} />
            </View>
          )}
          <View style={{ flex: 1 }}>
            <Button size="medium" variant="secondary" label={t('mobile.assignments.outbox.giveUp')} onPress={giveUp} />
          </View>
        </View>
      ) : null}
    </Card>
  );
}
