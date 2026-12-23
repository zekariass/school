import { useState } from 'react';
import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { RadioRow, Sheet, Text } from '../ui';

export interface Option {
  value: string;
  label: string;
}

/** One optional choice, picked from a sheet. An empty value is `noneLabel` ("Any"). */
export function ChoiceField({ label, value, noneLabel, options, onChange }: { label: string; value: string; noneLabel?: string; options: readonly Option[]; onChange: (value: string) => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights, spacing } = useAppTheme();
  const [open, setOpen] = useState(false);
  const all = [{ value: '', label: noneLabel ?? t('tutorDirectory.filters.any') }, ...options];
  const chosen = all.find((option) => option.value === value) ?? all[0]!;
  const row = { minHeight: controlHeights.primary, justifyContent: 'center' as const, paddingHorizontal: spacing[4], paddingVertical: spacing[2], borderRadius: radiusRoles.control, borderWidth: 1.5 };

  return (
    <>
      <Pressable accessibilityRole="button" accessibilityLabel={`${label}: ${chosen.label}`} onPress={() => setOpen(true)} style={{ ...row, borderColor: colors.input, backgroundColor: colors.raised }}>
        <Text variant="caption">{label}</Text>
        <Text>{chosen.label}</Text>
      </Pressable>
      {open ? (
        <Sheet visible title={label} onClose={() => setOpen(false)}>
          {all.map((option) => (
            <RadioRow
              key={option.value}
              label={option.label}
              selected={option.value === value}
              onPress={() => {
                onChange(option.value);
                setOpen(false);
              }}
            />
          ))}
        </Sheet>
      ) : null}
    </>
  );
}
