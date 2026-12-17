import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { ChildChips } from '@/components/fees/child-chips';
import { CreditCard } from '@/components/fees/credit-card';
import { FeesNeedConnection, FeesOff } from '@/components/fees/fee-ui';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen, Text } from '@/components/ui';
import { childrenWithFeeAccess, isUuid, listState } from '@/lib/fees/model';
import { refreshFees, useCredits } from '@/lib/fees/queries';
import { useMyChildren } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The credit the schools hold for the guardian's children and what happened to it. To look at only: using or returning credit is
 * the school's work. All children or one (the notices about credit name the child). Nothing is kept on the phone.
 */
export default function Credits() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const params = useLocalSearchParams<{ studentId?: string }>();
  const queryClient = useQueryClient();
  const children = useMyChildren();
  const [picked, setPicked] = useState<string | null | undefined>(undefined);
  const [refreshing, setRefreshing] = useState(false);
  const kids = useMemo(() => childrenWithFeeAccess(children.data?.children), [children.data?.children]);
  const fromRoute = isUuid(params.studentId) ? params.studentId : null;
  const selected = picked === undefined ? fromRoute : picked;
  const credits = useCredits(selected);
  const accounts = credits.data ?? [];
  const state = listState({ isPending: credits.isPending, isError: credits.isError, error: credits.error, fetchStatus: credits.fetchStatus, hasItems: accounts.length > 0 });

  async function refresh() {
    setRefreshing(true);
    try {
      await refreshFees(queryClient);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={t('family.fees.credit.title')} subtitle={t('family.fees.credit.subtitle')} icon={{ ios: 'banknote', android: 'account_balance_wallet' }} />
      <ChildChips kids={kids.map((child) => ({ studentId: child.studentId, name: child.givenName || child.displayName }))} selected={selected} onSelect={setPicked} />
      {state === 'loading' ? (
        <ActivityIndicator />
      ) : state === 'offline' ? (
        <FeesNeedConnection onRetry={() => void credits.refetch()} />
      ) : state === 'off' ? (
        <FeesOff />
      ) : state === 'error' ? (
        <ProblemBanner error={credits.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.credit.loadFailed')} onRetry={() => void credits.refetch()} />
      ) : state === 'empty' ? (
        <EmptyState icon={{ ios: 'banknote', android: 'payments' }} title={t('family.fees.credit.title')} body={t('family.fees.credit.empty')} />
      ) : (
        <>
          {accounts.map((credit) => (
            <CreditCard key={`${credit.studentId}-${credit.schoolId}-${credit.currencyCode}`} credit={credit} />
          ))}
          <Text variant="caption">{t('family.fees.credit.help')}</Text>
        </>
      )}
    </Screen>
  );
}
