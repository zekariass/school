import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { SCREEN_INSET } from '@/lib/theme/layout';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from '../ui';

/** The top of "Find a tutor": a soft brand band from edge to edge with one headline, one line and the button to the search. */
export function DirectoryHero({ onFind }: { onFind: () => void }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  return (
    <View style={{ marginHorizontal: -SCREEN_INSET, paddingHorizontal: spacing[6], paddingVertical: spacing[6], gap: spacing[3], alignItems: 'center', backgroundColor: colors.primarySoft }}>
      <Text variant="title" style={{ textAlign: 'center' }}>
        {t('mobile.tutoring.hero.title')}
      </Text>
      <Text style={{ textAlign: 'center' }}>{t('mobile.tutoring.intro')}</Text>
      <View style={{ alignSelf: 'stretch', flexDirection: 'row', justifyContent: 'center' }}>
        <Button fullWidth={false} label={t('mobile.tutoring.tabs.find')} onPress={onFind} />
      </View>
    </View>
  );
}
