import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { SegmentedControl, Text } from '@/components/ui';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The language of the certificate, among the school's content languages (the API's `languages`, the school's default first).
 * Named in the app's language by `languageLabel`; nothing here lists a language. Not offered when the school has only one.
 */
export function LanguagePicker({ languages, value, onChange }: { languages: readonly string[]; value: string; onChange: (language: string) => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  if (languages.length < 2) return null;
  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label">{t('mobile.certificates.language.label')}</Text>
      <SegmentedControl
        accessibilityLabel={t('mobile.certificates.language.label')}
        options={languages.map((code) => ({ value: code, label: languageLabel(code, locale) }))}
        value={value}
        onChange={onChange}
      />
    </View>
  );
}
