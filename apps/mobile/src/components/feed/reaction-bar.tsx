import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { nextReaction } from '@/lib/feed/reactions';
import { REACTIONS, type ReactionType } from '@/lib/feed/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

const GLYPH: Record<ReactionType, string> = { HEART: '❤️', LIKE: '👍', CLAP: '👏', STAR: '⭐' };

/**
 * The four reactions as plain 44 pt controls (no box) with their counts, one per person; yours is underlined in the brand colour. The tap answers at once
 * (the counts change before the server replies) and a second tap on your own takes it back. Each names itself, its count
 * and whether it is yours for screen readers. `children` (the comment button) sit in the same row.
 */
export function ReactionBar({
  counts,
  mine,
  disabled,
  onReact,
  children,
}: {
  counts: Record<string, number>;
  mine: ReactionType | null | undefined;
  disabled?: boolean;
  onReact: (next: ReactionType | null) => void;
  children?: ReactNode;
}) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();

  return (
    <View style={{ flexDirection: 'row', gap: spacing[1], flexWrap: 'wrap', alignItems: 'center' }}>
      {REACTIONS.map((reaction) => {
        const selected = mine === reaction;
        const count = counts[reaction] ?? 0;
        const name = t(`mobile.feed.reaction.${reaction}`);
        return (
          <Pressable
            key={reaction}
            accessibilityRole="button"
            accessibilityLabel={count > 0 ? t('mobile.feed.reactionWithCount', { name, count }) : name}
            accessibilityState={{ selected, disabled: !!disabled }}
            disabled={disabled}
            onPress={() => onReact(nextReaction(mine, reaction))}
            style={({ pressed }) => ({
              minHeight: minTouchTarget,
              minWidth: 44,
              paddingHorizontal: spacing[1],
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'center',
              gap: 4,
              // No box around a reaction: yours is marked by a brand line under it (and announced as selected).
              borderBottomWidth: 2,
              borderTopWidth: 2,
              borderTopColor: 'transparent',
              borderBottomColor: selected ? colors.primary : 'transparent',
              opacity: disabled ? 0.5 : pressed ? 0.6 : 1,
            })}>
            <Text accessibilityElementsHidden importantForAccessibility="no" style={{ fontSize: 16, lineHeight: 22 }}>
              {GLYPH[reaction]}
            </Text>
            {count > 0 ? (
              <Text variant="label" style={{ color: selected ? colors.brand : colors.mutedForeground }}>
                {count}
              </Text>
            ) : null}
          </Pressable>
        );
      })}
      {children}
    </View>
  );
}
