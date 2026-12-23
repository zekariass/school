import { router } from 'expo-router';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate, useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { reversedEntry } from '@/lib/fees/model';
import type { Credit, CreditEntry } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, SectionLabel, Text } from '../ui';

import { useMoney } from './fee-ui';

/**
 * The credit one school holds for one child: the API's balance, then what happened to it, newest first, with the amounts as the
 * API sent them (signed; nothing is added up here). No staff name, reference or reason is ever sent to a family.
 */
export function CreditCard({ credit }: { credit: Credit }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const balance = t('family.fees.credit.balance', { amount: money(credit.balanceMinor, credit.currencyCode) });
  return (
    <View style={{ gap: spacing[3], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <View accessible accessibilityLabel={[credit.studentName, credit.schoolName, balance].join(', ')} style={{ gap: spacing[1] }}>
        <Text variant="heading">{credit.studentName}</Text>
        <Text variant="caption">{credit.schoolName}</Text>
        <Text variant="title">{balance}</Text>
      </View>
      <SectionLabel label={t('family.fees.credit.history')} />
      {credit.entries.map((entry) => (
        <Movement key={entry.id} entry={entry} credit={credit} />
      ))}
    </View>
  );
}

function Movement({ entry, credit }: { entry: CreditEntry; credit: Credit }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const formatDate = useFormatCivilDate();
  const formatInstant = useFormatInstant(usePlaceOfSchool(credit.schoolId)?.timeZone);
  const reversed = reversedEntry(entry, credit.entries);
  const kind = t(`family.fees.credit.kinds.${entry.kind}`);
  const amount = money(entry.amountMinor, credit.currencyCode);
  const when = formatInstant(entry.createdAt);
  const takesBack = reversed ? t('family.fees.credit.reverses', { kind: t(`family.fees.credit.kinds.${reversed.kind}`) }) : null;
  const returned =
    entry.returnMethod && entry.returnedOn
      ? t('family.fees.credit.returned', { method: t(`school.fees.returnMethods.${entry.returnMethod}`), date: formatDate(entry.returnedOn) })
      : null;
  const invoiceId = entry.invoiceId;
  return (
    <View style={{ gap: spacing[1], borderTopWidth: 1, borderTopColor: colors.border, paddingTop: spacing[2] }}>
      <View accessible accessibilityLabel={[kind, amount, when, takesBack, returned].filter(Boolean).join(', ')} style={{ gap: spacing[1] }}>
        <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3] }}>
          <Text variant="label" style={{ flex: 1 }}>
            {kind}
          </Text>
          <Text variant="label">{amount}</Text>
        </View>
        <Text variant="caption">{when}</Text>
        {takesBack ? <Text variant="caption">{takesBack}</Text> : null}
        {returned ? <Text variant="caption">{returned}</Text> : null}
      </View>
      {invoiceId && entry.invoiceNumber ? (
        <Button
          variant="ghost"
          label={t('family.fees.credit.invoice', { number: entry.invoiceNumber })}
          onPress={() => router.push({ pathname: '/fees/invoice/[invoiceId]', params: { invoiceId } })}
        />
      ) : null}
    </View>
  );
}
