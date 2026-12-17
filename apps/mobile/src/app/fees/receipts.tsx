import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useMemo, useState } from 'react';
import { RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { ChildChips } from '@/components/fees/child-chips';
import { ReceiptList } from '@/components/fees/lists';
import { Screen } from '@/components/ui';
import { childrenWithFeeAccess, isUuid } from '@/lib/fees/model';
import { refreshFees } from '@/lib/fees/queries';
import { useMyChildren } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The receipts of the caller's children, newest first: proof of what was paid. All children or one; a page at a time. */
export default function Receipts() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const params = useLocalSearchParams<{ studentId?: string }>();
  const queryClient = useQueryClient();
  const children = useMyChildren();
  const [picked, setPicked] = useState<string | null | undefined>(undefined);
  const [refreshing, setRefreshing] = useState(false);
  const kids = useMemo(() => childrenWithFeeAccess(children.data?.children), [children.data?.children]);
  const fromRoute = isUuid(params.studentId) ? params.studentId : null;
  const selected = kids.length > 1 ? (picked === undefined ? fromRoute : picked) : null;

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
      <ScreenBand title={t('family.fees.receiptList.title')} subtitle={t('family.fees.receiptList.subtitle')} icon={{ ios: 'doc.text', android: 'receipt_long' }} />
      <ChildChips kids={kids.map((child) => ({ studentId: child.studentId, name: child.givenName || child.displayName }))} selected={selected} onSelect={setPicked} />
      <ReceiptList studentId={selected} />
    </Screen>
  );
}
