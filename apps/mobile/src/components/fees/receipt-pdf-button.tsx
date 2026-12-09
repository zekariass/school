import { useMutation } from '@tanstack/react-query';
import { useEffect } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { shareReceipt } from '@/lib/fees/receipt-share';
import { deviceReceiptShareDeps, purgeSharedReceipts } from '@/lib/fees/receipt-share-device';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from '../ui';

/** "Open or share PDF" of one receipt: fetched on the tap only, never ahead of time (low data) and never kept. */
export function ReceiptPdfButton({ receiptId, number }: { receiptId: string; number: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const share = useMutation({
    mutationFn: () => shareReceipt(receiptId, number, deviceReceiptShareDeps(t('mobile.fees.pdf.shareTitle'))),
    gcTime: 0,
  });

  // Leftovers of an app that was closed while the share sheet was open.
  useEffect(() => purgeSharedReceipts(), []);

  return (
    <View style={{ gap: spacing[2] }}>
      <Button label={share.isPending ? t('mobile.fees.pdf.preparing') : t('mobile.fees.pdf.open')} disabled={share.isPending} onPress={() => share.mutate()} />
      {share.data === 'unavailable' ? <Text accessibilityRole="alert">{t('mobile.fees.pdf.unavailable')}</Text> : null}
      {share.isError ? <ProblemBanner error={share.error} fallbackTitle={t('mobile.fees.pdf.failed')} fallbackBody={t('mobile.fees.pdf.failed')} /> : null}
    </View>
  );
}
