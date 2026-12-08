import type { ReactNode } from 'react';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { directoryGate } from '@/lib/tutor-directory/model';
import { useDirectoryCapabilities } from '@/lib/tutor-directory/queries';
import type { DirectoryCapabilities } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { Failure, NeedsConnection, NothingHere } from './states';

/** Nothing of the directory is drawn unless the API says this person may use it. */
export function DirectoryGate({ children }: { children: (capabilities: DirectoryCapabilities) => ReactNode }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const capabilities = useDirectoryCapabilities();
  const gate = directoryGate(capabilities.data, capabilities.error);
  const retry = () => void capabilities.refetch();

  if (gate === 'hidden') return <NothingHere />;
  if (gate === 'loading') return capabilities.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  if (gate === 'error' || !capabilities.data) return <Failure error={capabilities.error} fallback={t('tutorDirectory.loadFailed')} onRetry={retry} />;
  if (gate === 'not-verified') return <Text>{t('tutorDirectory.notVerified')}</Text>;
  return <>{children(capabilities.data)}</>;
}
