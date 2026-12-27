import { useState } from 'react';
import { RefreshControl, View } from 'react-native';

import { Screen } from '@/components/ui';
import { useCertificate } from '@/lib/certificates/queries';
import { viewState } from '@/lib/certificates/state';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { LanguagePicker } from './language-picker';
import { PrintActions } from './print-actions';
import { StateNotice } from './state-notice';
import { SummaryCard } from './summary-card';

/**
 * One student's certificate for one badge: a summary, the language, and Print / Save or share as PDF. Ids come from the route;
 * the name and the badge are read from the API and stay in memory.
 */
export function CertificateScreen({ schoolId, studentId, badgeId }: { schoolId: string; studentId: string; badgeId: string }) {
  const { colors, spacing } = useAppTheme();
  const [language, setLanguage] = useState<string | null>(null);
  const query = useCertificate(schoolId, studentId, badgeId, language);
  const view = query.data;
  const state = viewState(query, view !== undefined);

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={query.isRefetching && !query.isPlaceholderData} onRefresh={() => void query.refetch()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      {state !== 'ready' || !view ? (
        <StateNotice state={state === 'ready' ? 'loading' : state} error={query.error} onRetry={() => void query.refetch()} />
      ) : (
        <View style={{ gap: spacing[4] }}>
          <SummaryCard view={view} />
          <LanguagePicker languages={view.languages} value={view.language} onChange={setLanguage} />
          <PrintActions views={[view]} disabled={query.isPlaceholderData} />
        </View>
      )}
    </Screen>
  );
}
