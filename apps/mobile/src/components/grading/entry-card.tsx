import { router, type Href } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { createContext, useContext, type ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { ListGroup, ListRow, Text } from '../ui';

type EntryLayout = 'row' | 'door';

const EntryLayoutContext = createContext<EntryLayout>('row');

/**
 * Entries inside it are drawn as doors: two columns of tiles (icon, title, one line of help), the student home's way into its areas.
 * Entries outside it are single rows in their own frame.
 */
export function EntryDoors({ children }: { children: ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <EntryLayoutContext.Provider value="door">
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[3] }}>{children}</View>
    </EntryLayoutContext.Provider>
  );
}

export interface EntryCardProps {
  title: string;
  body: string;
  icon: { ios: string; android: string };
  href: Href;
  /** Kept for the callers that asked for a calmer entry: every entry is a calm row now. */
  quiet?: boolean;
  /** The amber highlight (what a student should notice, such as "Scan the class code"): a filled card with dark text. */
  highlight?: boolean;
}

/**
 * The way into an area from a home screen (a student has five tabs already, so a new area is opened from the home screen): a row
 * of a grouped list (icon tile, title, one line of help, chevron) in its own frame, or a door tile inside `EntryDoors`.
 */
export function EntryCard({ title, body, icon, href, highlight = false }: EntryCardProps) {
  const { colors, radiusRoles, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const layout = useContext(EntryLayoutContext);
  const symbol = { ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name'];
  const open = () => router.push(href);

  if (highlight) {
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={title}
        accessibilityHint={body}
        onPress={open}
        style={({ pressed }) => ({
          flexDirection: 'row',
          alignItems: 'center',
          gap: spacing[3],
          minHeight: minTouchTarget + 16,
          padding: spacing[4],
          borderRadius: radiusRoles.card,
          backgroundColor: colors.highlight,
          opacity: pressed ? 0.9 : 1,
          ...(layout === 'door' ? { width: '100%' as const } : {}),
        })}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{
            width: 40,
            height: 40,
            borderRadius: radiusRoles.control,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: 'rgba(0,0,0,0.1)',
          }}>
          <SymbolView name={symbol} size={22} tintColor={colors.highlightForeground} />
        </View>
        <View style={{ flex: 1, gap: 2 }}>
          <Text variant="heading" style={{ color: colors.highlightForeground }}>
            {title}
          </Text>
          <Text variant="callout" style={{ color: colors.highlightForeground }}>
            {body}
          </Text>
        </View>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView
            name={{ ios: 'arrow.right', android: 'arrow_forward', web: 'arrow_forward' }}
            size={18}
            tintColor={colors.highlightForeground}
          />
        </View>
      </Pressable>
    );
  }

  if (layout === 'door') {
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={title}
        accessibilityHint={body}
        onPress={open}
        style={({ pressed }) => ({
          width: '48%',
          gap: spacing[2],
          padding: spacing[3],
          borderRadius: radiusRoles.card,
          borderWidth: borderWidths.hairline,
          borderColor: colors.border,
          backgroundColor: pressed ? colors.pressed : colors.card,
        })}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{
            width: 40,
            height: 40,
            borderRadius: radiusRoles.control,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: colors.primarySoft,
          }}>
          <SymbolView name={symbol} size={22} tintColor={colors.brand} />
        </View>
        <Text variant="label">{title}</Text>
        <Text variant="caption">{body}</Text>
      </Pressable>
    );
  }

  return (
    <ListGroup>
      <ListRow icon={symbol} title={title} hint={body} accessibilityLabel={title} accessibilityHint={body} onPress={open} />
    </ListGroup>
  );
}
