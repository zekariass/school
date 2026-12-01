import { View } from 'react-native';

import { classColor, type MyClassLike } from '@/lib/people/classes';
import { readableOn } from '@/lib/theme/contrast';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { BandShapes } from './band';
import { ClassBadge } from './class-card';
import { Text } from './ui';

/**
 * The top of a class: the class's own colour with its badge, name and a few lines, and the text in whichever of black or
 * white reads better on that colour (a school may pick any colour). Decoration is hidden from screen readers.
 */
export function ClassBanner({
  cls,
  lines,
}: {
  cls: Pick<MyClassLike, 'id' | 'name' | 'color' | 'icon'>;
  /** Under the name: grade and year, student count, teachers. */
  lines: readonly (string | null | undefined)[];
}) {
  const { radii, spacing } = useAppTheme();
  const background = classColor(cls);
  const ink = readableOn(background);
  return (
    <View
      style={{
        backgroundColor: background,
        overflow: 'hidden',
        borderRadius: radii['2xl'],
        padding: spacing[5],
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[4],
      }}>
      <BandShapes color={ink} />
      <ClassBadge cls={cls} size={72} glass />
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="title" numberOfLines={2} style={{ color: ink }}>
          {cls.name}
        </Text>
        {lines.filter(Boolean).map((line) => (
          <Text key={line} variant="caption" numberOfLines={2} style={{ color: ink, opacity: 0.92 }}>
            {line}
          </Text>
        ))}
      </View>
    </View>
  );
}
