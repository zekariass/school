import type { ReactNode } from 'react';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { directoryGate } from '@/lib/tutor-directory/model';
import { useDirectoryCapabilities } from '@/lib/tutor-directory/queries';
import type { DirectoryCapabilities } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Notice } from '../ui';

import { Failure, NeedsConnection, NothingHere } from './states';

/**
 * Nothing of the directory is drawn unless the API says this person may use it. `frame` wraps the states that are not the open
 * directory (loading, failure, "nothing here", not verified) for a screen that lays its own content out (the profile with its bar).
 */
export function DirectoryGate({ children, frame }: { children: (capabilities: DirectoryCapabilities) => ReactNode; frame?: (state: ReactNode) => ReactNode }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const capabilities = useDirectoryCapabilities();
  const gate = directoryGate(capabilities.data, capabilities.error);
  const retry = () => void capabilities.refetch();
  const wrap = (state: ReactNode) => (frame ? frame(state) : state);

  if (gate === 'hidden') return wrap(<NothingHere />);
  if (gate === 'loading') return wrap(capabilities.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />);
  if (gate === 'error' || !capabilities.data) return wrap(<Failure error={capabilities.error} fallback={t('tutorDirectory.loadFailed')} onRetry={retry} />);
  if (gate === 'not-verified') return wrap(<Notice tone="info">{t('tutorDirectory.notVerified')}</Notice>);
  return <>{children(capabilities.data)}</>;
}
