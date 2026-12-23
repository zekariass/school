import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { gk } from '@/lib/groups/keys';
import { useEnrolment } from '@/lib/groups/queries';
import { cancelEnrolment } from '@/lib/groups/requests';
import { refundIfCancelled } from '@/lib/groups/rules';
import { FAMILY_CANCEL_REASONS, type FamilyCancelReason } from '@/lib/lessons/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { ProblemBanner } from '../problem-banner';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text } from '../ui';

/**
 * The family cancels a place with a reason from the closed list. **The refund figure is read again as the sheet opens** (the API's
 * `refundIfCancelledNowMinor` moves with the clock: the classes that start at least a day from now come back), and the sheet says
 * "about" and the figure as of that moment; the rule itself (24 hours, per class) and its refusal (`tutoring.cancel_window_passed`)
 * are the API's and shown in its words. Nothing is stored; the refund is returned by finance and shown on the enrolment afterwards.
 */
export function CancelEnrolmentSheet({ enrolmentId, onClose }: { enrolmentId: string; onClose: () => void }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const money = useMoney();
  const enrolment = useEnrolment(enrolmentId);
  const [reason, setReason] = useState<FamilyCancelReason | null>(null);
  const [asked, setAsked] = useState(false);
  const refetch = enrolment.refetch;
  // Fresh as it opens: the enrolment on the screen may be minutes old (the figure is shown only once it was asked again).
  useEffect(() => {
    void refetch().finally(() => setAsked(true));
  }, [refetch]);
  const fresh = !!enrolment.data && asked && !enrolment.isFetching;
  const refund = enrolment.data ? refundIfCancelled(enrolment.data) : undefined;
  const currency = enrolment.data?.currencyCode;

  const cancel = useMutation({
    gcTime: 0,
    // A cancellation is sensitive: offline it fails at once and is never queued to run later on its own.
    networkMode: 'always',
    mutationFn: () => cancelEnrolment(enrolmentId, reason!),
    onSuccess: (updated) => {
      client.setQueryData(gk.enrolment(enrolmentId), updated);
      void client.invalidateQueries({ queryKey: gk.enrolmentsRoot });
      onClose();
    },
  });
  useAnnounce(cancel.error instanceof ApiRequestError ? cancel.error.problem?.detail : null);

  return (
    <Sheet visible title={t('mobile.groups.cancel.title')} onClose={onClose}>
      {!fresh ? (
        <View accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ flexDirection: 'row', gap: spacing[3], alignItems: 'center' }}>
          <ActivityIndicator color={colors.primary} />
          <Text>{t('mobile.groups.cancel.checking')}</Text>
        </View>
      ) : refund !== undefined && currency ? (
        <Text>{t('mobile.groups.cancel.bodyRefund', { amount: money(refund, currency) })}</Text>
      ) : (
        <Text>{t('mobile.groups.cancel.bodyNothing')}</Text>
      )}
      <ChipSelect
        accessibilityLabel={t('mobile.groups.cancel.reason')}
        options={FAMILY_CANCEL_REASONS.map((code) => ({ value: code, label: t(`mobile.lessons.reasons.${code}`) }))}
        selected={reason ? [reason] : []}
        onChange={([next]) => setReason(next ?? null)}
      />
      {cancel.isError ? <ProblemBanner error={cancel.error} fallbackTitle={t('mobile.groups.cancel.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={t('mobile.groups.cancel.confirm')} disabled={!reason || !fresh} loading={cancel.isPending} onPress={() => cancel.mutate()} />
      <Button variant="secondary" label={t('mobile.groups.cancel.keep')} onPress={onClose} />
    </Sheet>
  );
}
