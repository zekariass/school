import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { Failure, NeedsConnection } from '@/components/tutor-inquiries/states';
import { Button, Card, EmptyState, Screen, Text } from '@/components/ui';
import { problemOf } from '@/lib/api-error';
import { blocksKey } from '@/lib/tutor-inquiries/keys';
import { blockedRoleLabel } from '@/lib/tutor-inquiries/labels';
import { useInquiryBlocks } from '@/lib/tutor-inquiries/queries';
import { unblockPerson } from '@/lib/tutor-inquiries/requests';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { useFormatDate } from '@/lib/tutor-inquiries/use-format-date';

/**
 * The people this person blocked in tutor conversations, by role label only (the API sends no name). Lifting a block lets them
 * contact this person again; whether a new inquiry may then start is the API's rule.
 */
export default function BlockedPeople() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const blocks = useInquiryBlocks();
  const formatDate = useFormatDate();
  const [problem, setProblem] = useState<string | null>(null);
  const lift = useMutation({
    gcTime: 0,
    mutationFn: unblockPerson,
    onSuccess: () => {
      setProblem(null);
      void client.invalidateQueries({ queryKey: blocksKey });
    },
    onError: (error) => setProblem(problemOf(error)?.detail ?? t('mobile.tutorInquiries.blocks.liftFailed')),
  });

  useAnnounce(problem);
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[3] }}>
      <Text tone="muted">{t('mobile.tutorInquiries.blocks.intro')}</Text>
      {problem ? (
        <Text tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {problem}
        </Text>
      ) : null}
      {blocks.isPending ? (
        blocks.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void blocks.refetch()} /> : <ActivityIndicator color={colors.primary} />
      ) : blocks.isError ? (
        <Failure error={blocks.error} onRetry={() => void blocks.refetch()} />
      ) : blocks.data.length === 0 ? (
        <View style={{ minHeight: 280 }}>
          <EmptyState icon={{ ios: 'hand.raised', android: 'block' }} title={t('mobile.tutorInquiries.blocks.emptyTitle')} body={t('mobile.tutorInquiries.blocks.emptyBody')} />
        </View>
      ) : (
        blocks.data.map((block) => (
          <Card key={block.id}>
            <Text variant="label">{t(blockedRoleLabel(block.blockedRole))}</Text>
            <Text variant="caption">{t('mobile.tutorInquiries.blocks.since', { date: formatDate(block.createdAt) })}</Text>
            <Button
              variant="secondary"
              fullWidth={false}
              label={t('mobile.tutorInquiries.blocks.lift')}
              accessibilityLabel={t('mobile.tutorInquiries.blocks.liftA11y', { who: t(blockedRoleLabel(block.blockedRole)) })}
              loading={lift.isPending && lift.variables === block.id}
              disabled={lift.isPending}
              onPress={() => lift.mutate(block.id)}
            />
          </Card>
        ))
      )}
    </Screen>
  );
}
