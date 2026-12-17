import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { STATUS_LABEL } from '@/lib/lesson-plans/labels';
import type { LessonPlanStatus } from '@/lib/lesson-plans/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** The status of a plan as a small pill: the word carries the meaning, the colour only helps. */
export function PlanStatusBadge({ status }: { status: LessonPlanStatus }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const tone =
    status === 'APPROVED' ? colors.success : status === 'CHANGES_REQUESTED' ? colors.destructive : status === 'SUBMITTED' ? colors.warning : colors.mutedForeground;
  return (
    <View style={{ alignSelf: 'flex-start', borderRadius: radii.full, borderWidth: 1, borderColor: tone, paddingHorizontal: 10, paddingVertical: 2 }}>
      <Text variant="caption" style={{ color: tone }}>
        {t(STATUS_LABEL[status])}
      </Text>
    </View>
  );
}
