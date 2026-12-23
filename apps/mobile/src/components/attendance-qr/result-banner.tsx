import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';

import { Avatar } from '@/components/avatar';
import { Text } from '@/components/ui';
import type { ScannedPerson, Tone } from '@/lib/attendance-qr/results';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { TONE_STYLE } from './tone-style';

export interface ResultBannerProps {
  tone: Tone;
  /** The sentence (already translated). */
  message: string;
  /** Beneath it, smaller: the API's own sentence for a refusal this app has no words for. */
  detail?: string | null;
  /** The person, only when the API returned one (first name and picture). */
  person?: ScannedPerson | null;
  size?: 'large' | 'row';
}

/** A result: symbol, sentence and, when the API named one, the person's first name and picture. Read aloud as one message. */
export function ResultBanner({ tone, message, detail, person, size = 'large' }: ResultBannerProps) {
  const { colors, radiusRoles, spacing } = useAppTheme();
  const style = TONE_STYLE[tone];
  const accent = style.accent(colors);
  const large = size === 'large';
  return (
    <View
      accessible
      // Only the newest result is announced; the rows of the list are read when the person moves over them.
      {...(large ? { accessibilityRole: 'alert' as const, accessibilityLiveRegion: 'assertive' as const } : {})}
      accessibilityLabel={detail ? `${message}. ${detail}` : message}
      style={{ flexDirection: 'row', overflow: 'hidden', borderRadius: radiusRoles.tag, backgroundColor: style.soft(colors) }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 4, backgroundColor: style.bar(colors) }} />
      <View style={{ flex: 1, flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: large ? spacing[4] : spacing[3] }}>
        {person ? <Avatar mediaId={person.avatarMediaId} name={person.firstName} seed={person.personId ?? person.firstName} config={person.avatarConfig} size={large ? 40 : 32} memoryOnly /> : null}
        <View style={{ flex: 1, gap: 2 }}>
          <Text variant={large ? 'heading' : 'label'}>{message}</Text>
          {detail ? <Text variant="caption">{detail}</Text> : null}
        </View>
        <SymbolView name={style.symbol as SymbolViewProps['name']} size={large ? 26 : 22} tintColor={accent} />
      </View>
    </View>
  );
}
