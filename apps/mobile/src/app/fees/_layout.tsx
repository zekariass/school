import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * The family's fees: what the children's schools billed, one invoice (and paying it), the status of a payment, the receipts and the credit.
 * A stack above the tabs of the guardian role (there is no fees tab: five tabs at most). A notification can open an invoice or a
 * receipt first, so every screen has its own back button. Titles are fixed words: no amount, number or name goes in a header.
 */
export default function FeesStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ headerTitle: '', title: t('family.fees.title') }} />
      <Stack.Screen name="invoice/[invoiceId]" options={{ headerTitle: '', title: t('mobile.fees.invoiceTitle') }} />
      <Stack.Screen name="credits" options={{ headerTitle: '', title: t('family.fees.credit.title') }} />
      <Stack.Screen name="receipts" options={{ headerTitle: '', title: t('family.fees.receiptList.title') }} />
      <Stack.Screen name="receipt/[receiptId]" options={{ headerTitle: '', title: t('mobile.fees.receiptTitle') }} />
      <Stack.Screen name="payment/[paymentId]" options={{ title: t('family.fees.paymentReturn.pageTitle') }} />
      <Stack.Screen name="returned" options={{ title: t('family.fees.paymentReturn.pageTitle') }} />
    </Stack>
  );
}
