import type { ReactNode } from 'react';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { tutorGate } from '@/lib/tutoring/own';
import { useTutorCapabilities } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';

/** Nothing of the tutor's own screens is drawn unless the API says this person is a tutor with a profile where the marketplace is on. */
export function TutorGate({ children }: { children: () => ReactNode }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const capabilities = useTutorCapabilities();
  const gate = tutorGate(capabilities.data, capabilities.error);
  const retry = () => void capabilities.refetch();
  if (gate === 'hidden') return <NothingHere />;
  if (gate === 'loading') return capabilities.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  if (gate === 'error') return <Failure error={capabilities.error} fallback={t('mobile.tutorServices.loadFailed')} onRetry={retry} />;
  return <>{children()}</>;
}
