import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { cardKinds, type ServiceKind } from '@/lib/tutoring/lessons';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { useAppTheme } from '@/lib/theme/theme-provider';
import type { CardService } from '@/lib/tutor-directory/types';

import { Text } from '../ui';

export const KIND_ICON: Record<ServiceKind, { ios: string; android: string }> = {
  ONLINE_VIDEO: { ios: 'video.fill', android: 'videocam' },
  ONLINE_AUDIO: { ios: 'mic.fill', android: 'mic' },
  HOME: { ios: 'house.fill', android: 'home' },
};

/** One kind of lesson as an icon and a word (the icon is decoration). */
export function KindLine({ kind }: { kind: ServiceKind }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const icon = KIND_ICON[kind];
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={16} tintColor={colors.mutedForeground} />
      </View>
      <Text variant="caption">{t(KIND_LABEL[kind])}</Text>
    </View>
  );
}

/** The kinds of individual lesson a card's services offer, one line each. */
export function CardKinds({ services }: { services: readonly CardService[] | undefined }) {
  const { spacing } = useAppTheme();
  const kinds = cardKinds(services);
  if (kinds.length === 0) return null;
  return (
    <View style={{ gap: spacing[1] }}>
      {kinds.map((kind) => (
        <KindLine key={kind} kind={kind} />
      ))}
    </View>
  );
}
