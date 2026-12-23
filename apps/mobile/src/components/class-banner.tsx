import { View } from 'react-native';

import { classColor, type MyClassLike } from '@/lib/people/classes';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ClassBadge } from './class-card';
import { Text } from './ui';

/**
 * The top of a class: a card with the class's own colour as its start edge and on its badge (the badge text is the readable one of
 * black or white on that colour, whatever colour a school picked), the name, the grade and year, and the student and teacher
 * lines. Decoration is hidden from screen readers.
 */
export function ClassBanner({
  cls,
  lines,
}: {
  cls: Pick<MyClassLike, 'id' | 'name' | 'color' | 'icon'>;
  /** Under the name: grade and year, student count, teachers. */
  lines: readonly (string | null | undefined)[];
}) {
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const [first, ...rest] = lines.filter(Boolean);
  return (
    <View
      style={{
        flexDirection: 'row',
        overflow: 'hidden',
        borderRadius: radiusRoles.card,
        borderWidth: borderWidths.hairline,
        borderColor: colors.border,
        backgroundColor: colors.card,
      }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 4, backgroundColor: classColor(cls) }} />
      <View style={{ flex: 1, gap: spacing[3], padding: spacing[4] }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
          <ClassBadge cls={cls} size={56} />
          <View style={{ flex: 1, gap: 2 }}>
            <Text variant="title2" numberOfLines={2}>
              {cls.name}
            </Text>
            {first ? (
              <Text variant="caption" numberOfLines={2}>
                {first}
              </Text>
            ) : null}
          </View>
        </View>
        {rest.length > 0 ? (
          <View style={{ gap: 2 }}>
            {rest.map((line) => (
              <Text key={line} variant="caption" tone="muted">
                {line}
              </Text>
            ))}
          </View>
        ) : null}
      </View>
    </View>
  );
}
