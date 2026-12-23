import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Button, Text } from '@/components/ui';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import type { ConsentItem } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { availableActions, decisionState, mediaOutcome, type ConsentAction } from '@school/validation/family';

export interface ConsentTarget {
  item: ConsentItem;
  child?: { studentId: string; schoolId: string; name: string };
}

/**
 * One consent request: what it is, my decision so far, the full text on demand, and the actions that
 * make sense now. For photos it says plainly what the decision means for the child.
 */
export function ConsentItemCard({
  item,
  child,
  busy,
  onDecide,
}: {
  item: ConsentItem;
  child?: { studentId: string; schoolId: string; name: string };
  busy: boolean;
  onDecide: (action: ConsentAction) => void;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const formatInstant = useFormatInstant();
  const [reading, setReading] = useState(false);
  const state = decisionState(item);
  const actions = availableActions(item);
  const name = child?.name ?? '';

  return (
    <View
      accessibilityLabel={t(`consent.type.${item.consentType}`)}
      style={{
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radiusRoles.card,
        borderWidth: item.outdated ? 2 : borderWidths.hairline,
        borderColor: item.outdated ? colors.destructive : colors.border,
        backgroundColor: colors.card,
      }}>
      <Text variant="heading">{t(`consent.type.${item.consentType}`)}</Text>
      <Text variant="callout" tone="muted">
        {t(`consent.typeHelp.${item.consentType}`, { child: name })}
      </Text>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView
            name={
              (state === 'GRANTED'
                ? { ios: 'checkmark.circle', android: 'check_circle', web: 'check_circle' }
                : state === 'NONE'
                  ? { ios: 'circle', android: 'radio_button_unchecked', web: 'radio_button_unchecked' }
                  : { ios: 'xmark.circle', android: 'cancel', web: 'cancel' }) as SymbolViewProps['name']
            }
            size={18}
            tintColor={state === 'GRANTED' ? colors.success : state === 'NONE' ? colors.mutedForeground : colors.destructive}
          />
        </View>
        <Text variant="label" tone={state === 'NONE' ? 'muted' : 'default'} style={{ flex: 1, color: state === 'GRANTED' ? colors.success : state === 'NONE' ? colors.mutedForeground : colors.destructive }}>
          {t('consent.yourDecision', { decision: t(`consent.state.${state}`) })}
        </Text>
      </View>
      {item.myDecision ? <Text variant="caption">{t('consent.decidedOn', { date: formatInstant(item.myDecision.decidedAt) })}</Text> : null}
      {item.outdated ? <Text variant="callout" tone="destructive">{t('consent.outdated')}</Text> : null}

      {item.consentType === 'MEDIA_PUBLICATION' && child ? (
        <View style={{ gap: spacing[1] }}>
          <Text variant="heading">
            {mediaOutcome(item.effectiveStatus?.status) === 'allowed'
              ? t('consent.mediaAllowed', { child: name })
              : t('consent.mediaBlocked', { child: name })}
          </Text>
          <Text variant="callout" tone="muted">
            {t('consent.strictest', { child: name })}
          </Text>
        </View>
      ) : null}

      {item.currentVersion ? (
        <View style={{ gap: spacing[2] }}>
          <Button
            variant="ghost"
            fullWidth={false}
            label={reading ? t('consent.hideText') : t('consent.readText')}
            accessibilityState={{ expanded: reading }}
            onPress={() => setReading(!reading)}
          />
          {reading ? (
            <View style={{ gap: spacing[1] }}>
              <Text variant="caption">
                {t('consent.version', { version: item.currentVersion.versionLabel })} · {item.currentVersion.languageCode}
              </Text>
              <Text selectable>{item.currentVersion.content}</Text>
            </View>
          ) : null}
        </View>
      ) : (
        <Text tone="muted">{t('consent.noPolicy')}</Text>
      )}

      {actions.length > 0 ? (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[3], marginTop: spacing[2] }}>
          {actions.map((action) => (
            <View key={action} style={{ flex: 1, minWidth: 140 }}>
              <Button
                size="medium"
                variant={action === 'GRANTED' ? 'primary' : 'secondary'}
                label={action === 'GRANTED' ? t('consent.grant') : action === 'DENIED' ? t('consent.deny') : t('consent.withdraw')}
                disabled={busy}
                onPress={() => onDecide(action)}
              />
            </View>
          ))}
        </View>
      ) : null}
    </View>
  );
}
