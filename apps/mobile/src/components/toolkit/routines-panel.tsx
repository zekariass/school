import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { Button, Card, EmptyState, ListGroup, ListRow, Text } from '@/components/ui';
import { useRoutineTemplates } from '@/lib/points/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** Routines and checklists of the school as a tick list for the class. Ticks live on the screen only. */
export function RoutinesPanel({ schoolId, classId }: { schoolId: string | undefined; classId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const templates = useRoutineTemplates(schoolId, classId);
  const [openId, setOpenId] = useState<string | null>(null);
  const [ticks, setTicks] = useState<Record<string, ReadonlySet<number>>>({});

  const list = templates.data ?? [];
  const open = list.find((template) => template.id === openId);

  if (templates.isPending) return <ActivityIndicator color={colors.primary} />;
  if (templates.isError && !templates.data) {
    return (
      <ProblemBanner
        error={templates.error}
        fallbackTitle={t('mobile.toolkit.routines.errorTitle')}
        fallbackBody={t('mobile.toolkit.routines.errorBody')}
        onRetry={() => void templates.refetch()}
      />
    );
  }
  if (list.length === 0) {
    return (
      <EmptyState
        icon={{ ios: 'checklist', android: 'checklist' }}
        title={t('mobile.toolkit.routines.emptyTitle')}
        body={t('mobile.toolkit.routines.emptyBody')}
      />
    );
  }

  if (open) {
    const done = ticks[open.id] ?? new Set<number>();
    const items = open.items;
    return (
      <View style={{ gap: spacing[4] }}>
        <Button variant="ghost" fullWidth={false} label={t('mobile.toolkit.routines.back')} onPress={() => setOpenId(null)} />
        <View style={{ gap: spacing[1] }}>
          <Text variant="title2">{open.title}</Text>
          {open.instructions ? <Text variant="callout" tone="muted">{open.instructions}</Text> : null}
          <Text variant="caption" accessibilityLiveRegion="polite">
            {t('mobile.toolkit.routines.progress', { done: done.size, total: items.length })}
          </Text>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ height: 6, borderRadius: 3, backgroundColor: colors.raised, overflow: 'hidden', marginTop: spacing[1] }}>
            <View style={{ height: 6, width: `${items.length === 0 ? 0 : Math.round((done.size / items.length) * 100)}%`, backgroundColor: colors.primary }} />
          </View>
        </View>
        <Card style={{ gap: 0, padding: spacing[2] }}>
          {items.map((item, index) => (
            <TickRow
              key={`${index}-${item.text ?? ''}`}
              text={item.text ?? ''}
              minutes={item.minutes}
              checked={done.has(index)}
              onToggle={() =>
                setTicks((current) => {
                  const next = new Set(current[open.id] ?? []);
                  if (!next.delete(index)) next.add(index);
                  return { ...current, [open.id]: next };
                })
              }
            />
          ))}
        </Card>
        <Button
          variant="secondary"
          label={t('mobile.toolkit.routines.clear')}
          disabled={done.size === 0}
          onPress={() => setTicks((current) => ({ ...current, [open.id]: new Set() }))}
        />
      </View>
    );
  }

  return (
    <ListGroup>
      {list.map((template) => (
        <ListRow
          key={template.id}
          icon={{ ios: 'checklist', android: 'checklist', web: 'checklist' }}
          title={template.title}
          hint={t('mobile.toolkit.routines.itemCount', { count: template.items.length })}
          accessibilityLabel={`${template.title}, ${t('mobile.toolkit.routines.itemCount', { count: template.items.length })}`}
          onPress={() => setOpenId(template.id)}
        />
      ))}
    </ListGroup>
  );
}

function TickRow({ text, minutes, checked, onToggle }: { text: string; minutes: number | undefined; checked: boolean; onToggle: () => void }) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="checkbox"
      accessibilityState={{ checked }}
      accessibilityLabel={minutes ? `${text}, ${t('mobile.toolkit.timer.minutes', { minutes })}` : text}
      onPress={onToggle}
      style={{ minHeight: minTouchTarget + 8, flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3] }}>
      <View
        style={{
          width: 28,
          height: 28,
          borderRadius: 6,
          borderWidth: 2,
          borderColor: checked ? colors.primary : colors.input,
          backgroundColor: checked ? colors.primary : 'transparent',
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        {checked ? <SymbolView name={{ ios: 'checkmark', android: 'check', web: 'check' }} size={16} tintColor={colors.primaryForeground} /> : null}
      </View>
      <Text style={{ flex: 1, textDecorationLine: checked ? 'line-through' : 'none', opacity: checked ? 0.6 : 1 }}>{text}</Text>
      {minutes ? (
        <Text variant="caption" tone="muted">
          {t('mobile.toolkit.timer.minutes', { minutes })}
        </Text>
      ) : null}
    </Pressable>
  );
}
