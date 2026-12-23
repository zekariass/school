import { useNetworkState } from 'expo-network';
import { useState } from 'react';
import { useTranslations } from 'use-intl';

import { Notice } from '@/components/ui';
import { useAgeText } from '@/lib/sync/age-text';

export interface OfflineNoteProps {
  /** The data on the screen is the phone's saved copy. */
  fromCache: boolean;
  /** When the server last confirmed it. */
  fetchedAt: number | undefined;
}

/** A warning notice: "Offline" with "Saved copy. Updated 3 h ago" under it. Shown only when the phone is offline or the data is its own copy. */
export function OfflineNote({ fromCache, fetchedAt }: OfflineNoteProps) {
  const t = useTranslations();
  const network = useNetworkState();
  const ageText = useAgeText();
  const [openedAt] = useState(() => Date.now());
  const offline = network.isConnected === false;
  if (!offline && !fromCache) return null;
  const age = fetchedAt !== undefined ? ageText(fetchedAt, openedAt) : null;
  const lines = [offline ? t('mobile.sync.offline') : null, fromCache && age ? t('mobile.sync.savedCopy', { age }) : null].filter(
    (line): line is string => line !== null,
  );
  return (
    <Notice tone="warning" accessible accessibilityRole="text" title={lines[0]}>
      {lines.length > 1 ? lines[1] : undefined}
    </Notice>
  );
}
