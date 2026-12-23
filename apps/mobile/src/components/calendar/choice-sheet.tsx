import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useMemo, useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, RadioRow, Sheet, Text, TextField } from '../ui';

export interface Choice {
  id: string;
  label: string;
}

/** Lowercase, no accents: "Ábebe" finds "abebe". */
function fold(text: string): string {
  return text.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
}

/**
 * Picks one of many (a class, a child, a time zone): the current choice on the screen and a sheet with a searchable list. Names
 * of children are held in memory only.
 */
export function ChoiceField({
  label,
  choices,
  value,
  onChange,
  emptyText,
  loading = false,
  error,
  disabled = false,
}: {
  label: string;
  choices: readonly Choice[];
  value: string | null;
  onChange: (id: string) => void;
  /** Shown when there is nothing to choose from. */
  emptyText: string;
  loading?: boolean;
  error?: string | undefined;
  disabled?: boolean;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights, spacing } = useAppTheme();
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const current = choices.find((choice) => choice.id === value);
  const shown = useMemo(() => choices.filter((choice) => fold(choice.label).includes(fold(query.trim()))), [choices, query]);
  return (
    <View style={{ gap: spacing[1] }}>
      <Text variant="label">{label}</Text>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`${label}: ${current?.label ?? t('mobile.calendar.form.choose')}`}
        accessibilityState={{ disabled }}
        disabled={disabled}
        onPress={() => setOpen(true)}
        style={{
          minHeight: controlHeights.primary,
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
          paddingHorizontal: spacing[4],
          borderRadius: radiusRoles.control,
          borderWidth: error ? 2 : 1.5,
          borderColor: error ? colors.destructive : colors.input,
          backgroundColor: colors.raised,
          opacity: disabled ? 0.5 : 1,
        }}>
        <Text style={{ flex: 1 }} tone={current ? 'default' : 'muted'}>
          {current?.label ?? t('mobile.calendar.form.choose')}
        </Text>
        <SymbolView name={{ ios: 'chevron.up.chevron.down', android: 'unfold_more', web: 'unfold_more' } as SymbolViewProps['name']} size={16} tintColor={colors.mutedForeground} />
      </Pressable>
      {error ? (
        <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      <Sheet visible={open} onClose={() => setOpen(false)} title={label}>
        {choices.length > 8 ? <TextField label={t('mobile.calendar.form.search')} value={query} onChangeText={setQuery} autoCapitalize="none" autoCorrect={false} /> : null}
        {loading ? <ActivityIndicator color={colors.primary} /> : null}
        <View style={{ gap: spacing[2] }}>
          {shown.map((choice) => {
            const on = choice.id === value;
            return (
              <RadioRow
                key={choice.id}
                label={choice.label}
                selected={on}
                onPress={() => {
                  onChange(choice.id);
                  setOpen(false);
                  setQuery('');
                }}
              />
            );
          })}
          {shown.length === 0 && !loading ? <Text tone="muted">{choices.length === 0 ? emptyText : t('mobile.calendar.form.noMatch')}</Text> : null}
        </View>
        <Button variant="secondary" label={t('common.cancel')} onPress={() => setOpen(false)} />
      </Sheet>
    </View>
  );
}
