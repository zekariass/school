import { SymbolView } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export interface AuthHeroProps {
  title: string;
  subtitle?: string | undefined;
  /** The brand row above the title (the app's tile and name): the first screen only. */
  brand?: boolean;
}

/**
 * The top of a sign-in screen: no panel, the page colour shows through. An optional brand row (a soft tile with the app's icon
 * and its name), the title in Title 1 and one line of help in the callout style. The tile is decoration, hidden from screen readers.
 */
export function AuthHero({ title, subtitle, brand = false }: AuthHeroProps) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[2] }}>
      {brand ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2], marginBottom: spacing[3] }}>
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{ width: 32, height: 32, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft }}>
            <SymbolView name={{ ios: 'graduationcap.fill', android: 'school', web: 'school' }} size={18} tintColor={colors.brand} />
          </View>
          <Text variant="label">{t('app.name')}</Text>
        </View>
      ) : null}
      <Text variant="title">{title}</Text>
      {subtitle ? (
        <Text variant="callout" tone="muted">
          {subtitle}
        </Text>
      ) : null}
    </View>
  );
}
