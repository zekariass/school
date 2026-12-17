import { useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { keyFor, type SubmitKey } from '@/lib/portfolio/composer';
import { gateProblemOf, type GateProblem } from '@/lib/portfolio/gate';
import { needsConnection } from '@/lib/portfolio/model';
import { refreshPortfolio } from '@/lib/portfolio/queries';
import { shareItemToStory } from '@/lib/portfolio/requests';
import type { PortfolioItem } from '@/lib/portfolio/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Sheet, Text } from '../ui';

import { ConfirmPanel, ConsentPanel } from './consent-panels';

/**
 * Sharing an approved item to the class story (U-26). The sheet says what is shared (the title and the pictures, as copies on the class
 * feed that the class's families see). A consent-gate refusal changes nothing and is explained here: a child without permission is named
 * (names only for a teacher who sees the roster), and with nobody else tagged the sharer's own statement is asked for. The same share
 * keeps its `Idempotency-Key` while the statement is unchanged. Whether the button exists at all is the item's `canShareToStory`.
 */
export function ShareSheet({ item, onClose, onDone }: { item: PortfolioItem | null; onClose: () => void; onDone?: () => void }) {
  return (
    <Sheet visible={!!item} onClose={onClose}>
      {item ? <ShareBody key={item.id} item={item} onClose={onClose} onDone={onDone} /> : null}
    </Sheet>
  );
}

function ShareBody({ item, onClose, onDone }: { item: PortfolioItem; onClose: () => void; onDone: (() => void) | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const submitKey = useRef<SubmitKey | null>(null);
  const [gate, setGate] = useState<GateProblem | null>(null);
  const [confirmed, setConfirmed] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const needsConfirmation = gate?.kind === 'confirmation_required';

  async function send() {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      submitKey.current = keyFor(submitKey.current, { confirmed }, randomUUID);
      await shareItemToStory(item.schoolId, item.id, confirmed, { idempotencyKey: submitKey.current.key });
      await refreshPortfolio(queryClient);
      onDone?.();
      onClose();
    } catch (failure) {
      const found = gateProblemOf(failure);
      setGate(found);
      if (!found) setError(needsConnection(failure) ? t('mobile.portfolio.review.offline') : (problemOf(failure)?.detail ?? t('mobile.portfolio.item.actionFailedBody')));
    } finally {
      setBusy(false);
    }
  }

  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="heading">{t('mobile.portfolio.item.shareTitle')}</Text>
      <Text>{t('mobile.portfolio.item.shareBody')}</Text>
      <ConsentPanel gate={gate?.kind === 'consent_missing' ? gate : null} known={new Map()} mode="share" />
      {needsConfirmation ? (
        <>
          <Text accessibilityRole="alert" accessibilityLiveRegion="assertive" variant="caption">
            {t('mobile.portfolio.gate.confirmationShare')}
          </Text>
          <ConfirmPanel checked={confirmed} onChange={setConfirmed} highlight={!confirmed} />
        </>
      ) : null}
      {error ? (
        <Text tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      <View style={{ gap: spacing[2] }}>
        <Button label={t('mobile.portfolio.item.share')} loading={busy} disabled={needsConfirmation && !confirmed} onPress={() => void send()} />
        <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
      </View>
    </View>
  );
}
