import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { useSaved } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * The heart that saves a tutor (and takes the tutor off again). It starts from the API's `saved` flag of the card in hand and
 * toggles at once; a refusal (the list is full: 409) is announced in the API's own words, under the heart when `withMessage`.
 */
export function SaveButton({ tutorId, name, saved: initial, withMessage = false }: { tutorId: string | undefined; name: string; saved: boolean | undefined; withMessage?: boolean }) {
  const t = useTranslations();
  const { colors, minTouchTarget, spacing } = useAppTheme();
  const { saved, busy, error, toggle } = useSaved(tutorId, initial);
  const problem = problemOf(error);
  useAnnounce(problem?.detail ?? (error ? t('mobile.tutoring.save.failed') : undefined));
  if (!tutorId) return null;
  return (
    <View style={{ alignItems: 'flex-end', gap: spacing[1] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t(saved ? 'mobile.tutoring.save.remove' : 'mobile.tutoring.save.add', { name })}
        accessibilityState={{ selected: saved, disabled: busy, busy }}
        disabled={busy}
        hitSlop={4}
        onPress={toggle}
        style={{ width: minTouchTarget, height: minTouchTarget, alignItems: 'center', justifyContent: 'center' }}>
        <SymbolView
          name={{ ios: saved ? 'heart.fill' : 'heart', android: 'favorite', web: 'favorite' } as SymbolViewProps['name']}
          size={26}
          tintColor={saved ? colors.destructive : colors.mutedForeground}
        />
      </Pressable>
      {withMessage && error ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {problem?.detail ?? t('mobile.tutoring.save.failed')}
        </Text>
      ) : null}
    </View>
  );
}
