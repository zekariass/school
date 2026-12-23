import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useMemo, useState } from 'react';
import { ActivityIndicator, Pressable, RefreshControl, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Card, EmptyState, Screen, Text } from '@/components/ui';
import { useBadges, useSheet } from '@/lib/certificates/queries';
import { selectedCertificates, toggleOff } from '@/lib/certificates/selection';
import { viewState } from '@/lib/certificates/state';
import { useMyClass } from '@/lib/people/queries';
import { iconFor } from '@/lib/points/categories';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { LanguagePicker } from './language-picker';
import { PrintActions } from './print-actions';
import { StateNotice } from './state-notice';

/**
 * A teacher prints one badge for the class: pick the badge, the language, switch off any holder who should not get one (all on by
 * default), then Print or Save/share as one PDF with one certificate per page. Templates and art are edited on the web only.
 * Names live in memory; the class and the badge are ids.
 */
export function ClassCertificatesScreen({ classId }: { classId: string }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const { cls, query: mine } = useMyClass(classId);
  const schoolId = cls?.schoolId ?? '';
  const badges = useBadges(schoolId);
  const [badgeId, setBadgeId] = useState<string | null>(null);
  const [language, setLanguage] = useState<string | null>(null);
  const [off, setOff] = useState<ReadonlySet<string>>(new Set());
  const sheet = useSheet(schoolId, classId, badgeId, language);
  const data = sheet.data;
  const chosen = useMemo(() => (data ? selectedCertificates(data.certificates, off) : []), [data, off]);

  function pickBadge(id: string) {
    setBadgeId(id);
    setLanguage(null);
    setOff(new Set());
  }

  const listState = viewState(badges, badges.data !== undefined);
  const sheetState = badgeId === null ? 'ready' : viewState(sheet, data !== undefined);

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={false} onRefresh={() => void (badgeId ? sheet.refetch() : badges.refetch())} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      {!cls && mine.isPending ? (
        <ActivityIndicator color={colors.primary} accessibilityLabel={t('mobile.certificates.loading')} />
      ) : !cls ? (
        <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.certificates.notFound.title')} body={t('mobile.certificates.notFound.body')} />
      ) : listState !== 'ready' ? (
        <StateNotice state={listState} error={badges.error} onRetry={() => void badges.refetch()} />
      ) : (
        <>
          <View style={{ gap: spacing[2] }}>
            <Text variant="heading">{t('mobile.certificates.class.pickBadge')}</Text>
            {(badges.data ?? []).length === 0 ? (
              <Text tone="muted">{t('mobile.certificates.class.noBadges')}</Text>
            ) : (
              <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.certificates.class.pickBadge')} style={{ gap: spacing[2] }}>
                {(badges.data ?? []).map((badge) => {
                  const selected = badge.id === badgeId;
                  const icon = iconFor(badge.icon);
                  return (
                    <Pressable
                      key={badge.id}
                      accessibilityRole="radio"
                      accessibilityState={{ selected }}
                      accessibilityLabel={badge.name}
                      onPress={() => pickBadge(badge.id)}
                      style={{
                        minHeight: minTouchTarget + 8,
                        flexDirection: 'row',
                        alignItems: 'center',
                        gap: spacing[3],
                        paddingHorizontal: spacing[4],
                        borderRadius: radii.xl,
                        borderWidth: 1,
                        borderColor: selected ? colors.primary : colors.border,
                        backgroundColor: selected ? colors.accent : colors.card,
                      }}>
                      <SymbolView
                        name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']}
                        size={26}
                        tintColor={selected ? colors.accentForeground : colors.primary}
                      />
                      <Text variant="label" style={{ flex: 1, color: selected ? colors.accentForeground : colors.foreground }} numberOfLines={2}>
                        {badge.name}
                      </Text>
                    </Pressable>
                  );
                })}
              </View>
            )}
          </View>

          {badgeId === null ? null : sheetState !== 'ready' || !data ? (
            <StateNotice state={sheetState === 'ready' ? 'loading' : sheetState} error={sheet.error} onRetry={() => void sheet.refetch()} />
          ) : data.certificates.length === 0 ? (
            <EmptyState
              icon={{ ios: 'rosette', android: 'workspace_premium' }}
              title={t('mobile.certificates.class.emptyTitle')}
              body={t('mobile.certificates.class.emptyBody')}
            />
          ) : (
            <View style={{ gap: spacing[4] }}>
              <LanguagePicker languages={data.languages} value={data.language} onChange={setLanguage} />
              <Card>
                <Text variant="heading">{t('mobile.certificates.class.holders')}</Text>
                {data.certificates.map((view) => {
                  const on = !off.has(view.studentId);
                  return (
                    <View key={view.studentId} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget }}>
                      <Text style={{ flex: 1 }} numberOfLines={2}>
                        {view.studentName}
                      </Text>
                      <Switch
                        accessibilityLabel={t('mobile.certificates.class.includeLabel', { name: view.studentName })}
                        value={on}
                        onValueChange={() => setOff((current) => toggleOff(current, view.studentId))}
                        trackColor={{ true: colors.primary, false: colors.border }}
                      />
                    </View>
                  );
                })}
              </Card>
              {data.truncated ? (
                <Text accessibilityRole="alert" tone="muted">
                  {t('mobile.certificates.class.truncated')}
                </Text>
              ) : null}
              <Text variant="label">{t('mobile.certificates.class.count', { count: chosen.length })}</Text>
              <PrintActions views={chosen} disabled={sheet.isPlaceholderData} />
            </View>
          )}
        </>
      )}
    </Screen>
  );
}
