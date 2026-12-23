import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Card, Text } from '@/components/ui';
import { awardDate } from '@/lib/certificates/date-line';
import { DESIGN_LABEL, ORIENTATION_LABEL, PAPER_LABEL } from '@/lib/certificates/labels';
import type { CertificateView } from '@/lib/certificates/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

function labelOf<K extends string>(map: Readonly<Record<string, K>>, key: string): K | null {
  return map[key] ?? null;
}

/**
 * A native summary of what will be printed: the school, the student, the badge, the date (in the school's zone and calendar,
 * never the phone's) and the template's design and paper. It is not a preview of the page: the system's print dialog is.
 */
export function SummaryCard({ view }: { view: CertificateView }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale } = usePreferences();
  const date = awardDate({ awardedAt: view.awardedAt, timeZone: view.school.timeZone, calendarCode: view.school.calendarCode, language: locale });
  const design = labelOf(DESIGN_LABEL, view.template.design);
  const paper = labelOf(PAPER_LABEL, view.template.pageSize);
  const orientation = labelOf(ORIENTATION_LABEL, view.template.orientation);
  const rows: [string, string][] = [
    [t('mobile.certificates.summary.school'), view.school.name],
    [t('mobile.certificates.summary.student'), view.studentName],
    [t('mobile.certificates.summary.badge'), view.badge.name],
    ...(date ? [[t('mobile.certificates.summary.awarded'), date] as [string, string]] : []),
    ...(design ? [[t('mobile.certificates.summary.design'), t(design)] as [string, string]] : []),
    ...(paper && orientation ? [[t('mobile.certificates.summary.paper'), t('mobile.certificates.summary.paperValue', { size: t(paper), orientation: t(orientation) })] as [string, string]] : []),
  ];
  return (
    <Card accessible accessibilityLabel={rows.map(([label, value]) => `${label}: ${value}`).join('. ')}>
      {rows.map(([label, value]) => (
        <View key={label} style={{ gap: spacing[1] }}>
          <Text variant="caption">{label}</Text>
          <Text variant="label">{value}</Text>
        </View>
      ))}
    </Card>
  );
}
