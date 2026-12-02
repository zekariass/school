import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { STATE_LABEL } from '@/lib/assignments/labels';
import type { RosterState } from '@/lib/assignments/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** The state of a student's work as a small pill: the word carries the meaning, the colour only helps. */
export function StateBadge({ state }: { state: RosterState }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const tone =
    state === 'RETURNED' || state === 'EXCUSED'
      ? colors.success
      : state === 'MISSING' || state === 'RESUBMIT_REQUESTED'
        ? colors.destructive
        : state === 'SUBMITTED'
          ? colors.warning
          : colors.mutedForeground;
  return (
    <View style={{ alignSelf: 'flex-start', borderRadius: radii.full, borderWidth: 1, borderColor: tone, paddingHorizontal: 10, paddingVertical: 2 }}>
      <Text variant="caption" style={{ color: tone }}>
        {t(STATE_LABEL[state])}
      </Text>
    </View>
  );
}
