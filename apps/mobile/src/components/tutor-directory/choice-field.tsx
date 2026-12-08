import { useState } from 'react';
import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Sheet, Text } from '../ui';

export interface Option {
  value: string;
  label: string;
}

/** One optional choice, picked from a sheet. An empty value is `noneLabel` ("Any"). */
export function ChoiceField({ label, value, noneLabel, options, onChange }: { label: string; value: string; noneLabel?: string; options: readonly Option[]; onChange: (value: string) => void }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(false);
  const all = [{ value: '', label: noneLabel ?? t('tutorDirectory.filters.any') }, ...options];
  const chosen = all.find((option) => option.value === value) ?? all[0]!;
  const row = { minHeight: minTouchTarget, justifyContent: 'center' as const, paddingHorizontal: spacing[4], paddingVertical: spacing[2], borderRadius: radii.lg, borderWidth: 1 };

  return (
    <>
      <Pressable accessibilityRole="button" accessibilityLabel={`${label}: ${chosen.label}`} onPress={() => setOpen(true)} style={{ ...row, borderColor: colors.input, backgroundColor: colors.card }}>
        <Text variant="caption">{label}</Text>
        <Text>{chosen.label}</Text>
      </Pressable>
      {open ? (
        <Sheet visible title={label} onClose={() => setOpen(false)}>
          {all.map((option) => (
            <Pressable
              key={option.value}
              accessibilityRole="radio"
              accessibilityState={{ selected: option.value === value }}
              accessibilityLabel={option.label}
              onPress={() => {
                onChange(option.value);
                setOpen(false);
              }}
              style={{ ...row, borderColor: option.value === value ? colors.primary : colors.border }}>
              <Text>{option.label}</Text>
            </Pressable>
          ))}
        </Sheet>
      ) : null}
    </>
  );
}
