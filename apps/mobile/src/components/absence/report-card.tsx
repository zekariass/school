import type { ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Card, Tag, Text, type TagProps } from '@/components/ui';
import { isReasonCode, reportStatus } from '@/lib/absence/form';
import type { AbsenceReport } from '@/lib/absence/queries';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { useAppTheme } from '@/lib/theme/theme-provider';

export interface AbsenceReportCardProps {
  report: AbsenceReport;
  /** The teacher's inbox names the child; a parent's own list does not need to. */
  showStudent?: boolean;
  actions?: ReactNode;
}

/** One absence report: dates, who it is about, the reason when the viewer may read it, and where it stands. */
export function AbsenceReportCard({ report, showStudent = false, actions }: AbsenceReportCardProps) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const format = useFormatCivilDate();
  const status = reportStatus(report.status);
  const tone: TagProps['tone'] = status === 'ACKNOWLEDGED' ? 'success' : status === 'DECLINED' ? 'danger' : status === 'SUBMITTED' ? 'warning' : 'neutral';
  const statusText = status === 'UNKNOWN' ? report.status : t(`mobile.absence.status.${status}`);
  const dates = report.fromDate === report.toDate ? format(report.fromDate) : t('mobile.absence.range', { from: format(report.fromDate), to: format(report.toDate) });
  const reason = report.reasonCode && isReasonCode(report.reasonCode) ? t(`mobile.absence.reason.${report.reasonCode}`) : null;
  const waiting = status === 'SUBMITTED';

  return (
    <Card style={waiting ? { borderColor: colors.warningFill, borderWidth: 1.5, borderStartWidth: 4 } : undefined}>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[2] }}>
        {showStudent && report.studentName ? (
          <Text variant="heading" style={{ flex: 1 }}>
            {report.studentName}
          </Text>
        ) : (
          <Text variant="label" style={{ flex: 1 }}>
            {dates}
          </Text>
        )}
        <View accessible accessibilityLabel={t('mobile.absence.statusLabel', { status: statusText })}>
          <Tag tone={tone} label={statusText} />
        </View>
      </View>
      {showStudent && report.studentName ? <Text variant="callout" tone="muted">{dates}</Text> : null}
      {reason ? (
        <View style={{ alignSelf: 'flex-start' }}>
          <Tag label={reason} />
        </View>
      ) : null}
      {report.note ? <Text>{report.note}</Text> : null}
      {report.decisionNote ? <Text variant="callout" tone="muted">{t('mobile.absence.decisionNote', { note: report.decisionNote })}</Text> : null}
      {actions}
    </Card>
  );
}
