import { SymbolView } from 'expo-symbols';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { classColor, classGlyph, type MyClassLike } from '@/lib/people/classes';
import { readableOn } from '@/lib/theme/contrast';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Tag, Text } from './ui';

export interface ClassBadgeProps {
  cls: Pick<MyClassLike, 'id' | 'name' | 'color' | 'icon'>;
  size?: number;
  /** On the class's own colour (the banner): a translucent white tile instead of the solid colour. */
  glass?: boolean;
}

/** The class's coloured badge with its icon (or first letter), text by `readableOn`. Decorative: the name is read next to it. */
export function ClassBadge({ cls, size = 40, glass = false }: ClassBadgeProps) {
  const { radiusRoles } = useAppTheme();
  const own = classColor(cls);
  const background = glass ? 'rgba(255,255,255,0.25)' : own;
  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{
        width: size,
        height: size,
        borderRadius: size >= 56 ? radiusRoles.card : radiusRoles.control,
        backgroundColor: background,
        alignItems: 'center',
        justifyContent: 'center',
      }}>
      <Text variant="title" allowFontScaling={false} style={{ color: readableOn(own), fontSize: size * 0.5, lineHeight: size * 0.7 }}>
        {classGlyph(cls)}
      </Text>
    </View>
  );
}

export interface ClassCardProps {
  cls: Pick<MyClassLike, 'id' | 'name' | 'color' | 'icon'>;
  /** Lines under the name (grade, student count, teachers). */
  lines: readonly (string | null | undefined)[];
  /** A status tag under the lines (archived). */
  tag?: string | undefined;
  onPress?: () => void;
  accessibilityLabel: string;
  trailing?: ReactNode;
  /** `tile` (default): a card for a two-column grid (badge and chevron on top, name and lines below). `row`: a row of a grouped list. */
  layout?: 'tile' | 'row';
}

/**
 * A class as a tile of a two-column grid (`ClassGrid`): the class's coloured badge with a chevron, the name and a few lines. As a
 * `row` it is one line of a `ListGroup` (the student home).
 */
export function ClassCard({ cls, lines, tag, onPress, accessibilityLabel, trailing, layout = 'tile' }: ClassCardProps) {
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const chevron = trailing ?? (onPress ? (
    <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' }} size={14} tintColor={colors.tertiaryForeground} />
  ) : null);
  const text = (
    <View style={{ flex: layout === 'row' ? 1 : undefined, gap: 2 }}>
      <Text variant={layout === 'row' ? 'label' : 'heading'} numberOfLines={2}>
        {cls.name}
      </Text>
      {lines.filter(Boolean).map((line) => (
        <Text key={line} tone="muted" variant="caption" numberOfLines={2}>
          {line}
        </Text>
      ))}
      {tag ? (
        <View style={{ alignSelf: 'flex-start', marginTop: spacing[1] }}>
          <Tag tone="neutral" label={tag} />
        </View>
      ) : null}
    </View>
  );
  const content =
    layout === 'row' ? (
      <View>
        {/* The divider above the row, inset to the text (a `ListGroup` clips the first one). */}
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ height: borderWidths.hairline, marginStart: spacing[3] + 40 + spacing[3], backgroundColor: colors.border }} />
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3], minHeight: 56 }}>
          <ClassBadge cls={cls} />
          {text}
          {chevron}
        </View>
      </View>
    ) : (
      <View style={{ flex: 1, gap: spacing[3], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: borderWidths.hairline, borderColor: colors.border, backgroundColor: colors.card }}>
        <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'flex-start' }}>
          <ClassBadge cls={cls} />
          {chevron}
        </View>
        {text}
      </View>
    );
  if (!onPress) {
    return (
      <View accessible accessibilityLabel={accessibilityLabel} style={{ flex: layout === 'row' ? undefined : 1 }}>
        {content}
      </View>
    );
  }
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      onPress={onPress}
      style={({ pressed }) => ({ flex: layout === 'row' ? undefined : 1, opacity: pressed ? 0.85 : 1 })}>
      {content}
    </Pressable>
  );
}

/** Class tiles in two columns (a last odd tile keeps its column width). */
export function ClassGrid({ children }: { children: ReactNode[] }) {
  const { spacing } = useAppTheme();
  const items = children.filter(Boolean);
  const rows: ReactNode[][] = [];
  for (let i = 0; i < items.length; i += 2) rows.push(items.slice(i, i + 2));
  return (
    <View style={{ gap: spacing[3] }}>
      {rows.map((row, index) => (
        <View key={index} style={{ flexDirection: 'row', gap: spacing[3] }}>
          {row}
          {row.length === 1 ? <View style={{ flex: 1 }} /> : null}
        </View>
      ))}
    </View>
  );
}
