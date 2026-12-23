import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState, type ReactNode } from 'react';
import { Pressable, View, type StyleProp, type ViewStyle } from 'react-native';

import { iconToneColors, iconToneFor, type IconTone } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { SectionLabel } from './section-label';
import { Text } from './text';

/** Where the inset of a divider starts: the row padding plus the icon tile and its gap (rows without an icon use the row padding). */
const ROW_PADDING = 16;
const TILE = 40;

/** The key a row's icon is coloured by: its iOS symbol name (the same in every language). */
export function iconKey(icon: SymbolViewProps['name']): string {
  return typeof icon === 'string' ? icon : (icon.ios ?? icon.android ?? icon.web ?? '');
}
const TILE_GAP = 12;

export interface ListGroupProps {
  children: ReactNode;
  /** A section label (overline and rule) above the frame. */
  label?: string | undefined;
  style?: StyleProp<ViewStyle>;
}

/**
 * Rows grouped in one surface (the card fill, a hairline border, radius 8) with a hairline divider between them, inset to the
 * text of the row: the design's grouped list, one frame instead of a card per row. A row may render nothing (a link that is not
 * offered to this person): when no row shows anything the frame, and the label, are not drawn.
 */
export function ListGroup({ children, label, style }: ListGroupProps) {
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const [empty, setEmpty] = useState(true);
  // Each row draws the divider above itself; the first one is pulled out of the frame (and clipped), so a row that renders
  // nothing leaves no gap and no double line.
  return (
    <View style={[{ gap: empty ? 0 : spacing[3] }, style]}>
      {label && !empty ? <SectionLabel label={label} /> : null}
      <View
        style={{
          backgroundColor: colors.card,
          borderRadius: radiusRoles.card,
          borderWidth: empty ? 0 : borderWidths.hairline,
          borderColor: colors.border,
          overflow: 'hidden',
        }}>
        <View style={{ marginTop: -borderWidths.hairline }} onLayout={(event) => setEmpty(event.nativeEvent.layout.height < 1)}>
          {children}
        </View>
      </View>
    </View>
  );
}

export interface ListRowProps {
  title: string;
  hint?: string | undefined;
  /** A decorative icon in a soft tile before the text. */
  icon?: SymbolViewProps['name'] | undefined;
  /** The icon tile's colour; by default a steady one chosen from the icon's name (`iconToneFor`). */
  tone?: IconTone | undefined;
  /** Instead of the icon: the person's initials in the soft tile (decoration: the title names the person). */
  initials?: string | undefined;
  /** Something between the text and the chevron (a count, a tag). */
  trailing?: ReactNode;
  /** What a screen reader says where the row shows two short lines. */
  accessibilityLabel?: string | undefined;
  accessibilityHint?: string | undefined;
  onPress?: (() => void) | undefined;
  /** The chevron at the end (default: shown when the row is pressable). */
  chevron?: boolean | undefined;
  disabled?: boolean | undefined;
}

/** A row of a `ListGroup` (it draws the divider above itself; use it only inside one): an optional icon tile, a title with one line of help, and a chevron; at least 56 pt high. */
export function ListRow({
  title,
  hint,
  icon,
  tone,
  initials,
  trailing,
  accessibilityLabel,
  accessibilityHint,
  onPress,
  chevron,
  disabled = false,
}: ListRowProps) {
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const showChevron = chevron ?? onPress !== undefined;
  const look = iconToneColors(tone ?? (icon ? iconToneFor(iconKey(icon)) : 'primary'), colors);
  const body = (
    <>
      {icon || initials ? (
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{
            width: TILE,
            height: TILE,
            borderRadius: radiusRoles.control,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: look.soft,
          }}>
          {icon ? (
            <SymbolView name={icon} size={22} tintColor={look.ink} />
          ) : (
            <Text variant="label" dense style={{ color: look.ink }}>
              {initials}
            </Text>
          )}
        </View>
      ) : null}
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="label">{title}</Text>
        {hint ? <Text variant="caption">{hint}</Text> : null}
      </View>
      {trailing}
      {showChevron ? (
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView
            name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' }}
            size={14}
            tintColor={colors.tertiaryForeground}
          />
        </View>
      ) : null}
    </>
  );
  const frame = {
    flexDirection: 'row',
    alignItems: 'center',
    gap: TILE_GAP,
    minHeight: 56,
    paddingHorizontal: ROW_PADDING,
    paddingVertical: spacing[3],
  } as const;
  const divider = (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{
        height: borderWidths.hairline,
        marginStart: icon || initials ? ROW_PADDING + TILE + TILE_GAP : ROW_PADDING,
        backgroundColor: colors.border,
      }}
    />
  );
  if (!onPress)
    return (
      <View>
        {divider}
        <View style={frame}>{body}</View>
      </View>
    );
  return (
    <View>
      {divider}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={accessibilityLabel ?? (hint ? `${title}. ${hint}` : title)}
        accessibilityHint={accessibilityHint}
        accessibilityState={{ disabled }}
        disabled={disabled}
        onPress={onPress}
        style={({ pressed }) => [frame, { backgroundColor: pressed ? colors.pressed : 'transparent', opacity: disabled ? 0.55 : 1 }]}>
        {body}
      </Pressable>
    </View>
  );
}
