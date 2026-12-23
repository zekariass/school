import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { Button, Text } from '@/components/ui';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { usePrintCertificates } from '@/lib/certificates/queries';
import type { CertificateView } from '@/lib/certificates/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Print and "Save or share as PDF" for the certificates on screen. The print dialog and the PDF are the system's: the phone
 * shows its own preview, and the PDF is deleted as soon as the share sheet closes. Nothing is stored or sent anywhere else.
 */
export function PrintActions({ views, disabled = false }: { views: readonly CertificateView[]; disabled?: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const job = usePrintCertificates(t('mobile.certificates.shareTitle'));
  const printing = job.isPending && job.variables?.action === 'print';
  const sharing = job.isPending && job.variables?.action === 'share';
  const unavailable = job.data === 'unavailable';
  const failed = job.isError && !problemOf(job.error);
  const notice = unavailable ? t('mobile.certificates.errors.shareUnavailable') : failed ? t('mobile.certificates.errors.pdfBody') : null;
  useAnnounce(job.isPending ? t('mobile.certificates.preparing') : notice);

  return (
    <View style={{ gap: spacing[3] }}>
      <Button
        label={t('mobile.certificates.actions.print')}
        loading={printing}
        disabled={disabled || views.length === 0 || job.isPending}
        onPress={() => job.mutate({ action: 'print', views })}
      />
      <Button
        variant="ghost"
        label={t('mobile.certificates.actions.share')}
        loading={sharing}
        disabled={disabled || views.length === 0 || job.isPending}
        onPress={() => job.mutate({ action: 'share', views })}
      />
      {job.isPending ? (
        <Text variant="caption" accessibilityRole="progressbar" accessibilityLabel={t('mobile.certificates.preparing')}>
          {t('mobile.certificates.preparing')}
        </Text>
      ) : null}
      {job.isError && problemOf(job.error) ? (
        <ProblemBanner error={job.error} fallbackTitle={t('mobile.certificates.errors.pdfTitle')} fallbackBody={t('mobile.certificates.errors.pdfBody')} />
      ) : null}
      {notice ? (
        <Text accessibilityRole="alert" tone="destructive">
          {notice}
        </Text>
      ) : null}
      <Text variant="caption">{t('mobile.certificates.privacyNote')}</Text>
    </View>
  );
}
