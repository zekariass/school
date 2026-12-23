import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import type { PlaceReason } from '@/lib/groups/types';

import { ProblemBanner } from '../problem-banner';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text } from '../ui';

/**
 * A reason from a closed list, then a confirmation: the family withdraws a request or ends a place, the tutor declines a request or
 * removes a learner. Nothing was paid, so nothing is said about money. The mutation is `gcTime: 0` and `networkMode: 'always'` (offline it
 * fails at once, nothing is queued); the API's refusal is shown in its own words. The chosen reason is this sheet's state only.
 */
export function PlaceReasonSheet({
  title,
  body,
  confirmLabel,
  codes,
  reasonText,
  run,
  onDone,
  onClose,
}: {
  title: string;
  body: string;
  confirmLabel: string;
  codes: readonly PlaceReason[];
  reasonText: (code: PlaceReason) => string;
  run: (code: PlaceReason) => Promise<unknown>;
  onDone: () => void;
  onClose: () => void;
}) {
  const t = useTranslations();
  const [reason, setReason] = useState<PlaceReason | null>(null);
  const end = useMutation({
    gcTime: 0,
    networkMode: 'always',
    mutationFn: (code: PlaceReason) => run(code),
    onSuccess: () => {
      onDone();
      onClose();
    },
  });
  useAnnounce(end.error instanceof ApiRequestError ? end.error.problem?.detail : null);

  return (
    <Sheet visible title={title} onClose={onClose}>
      <Text>{body}</Text>
      <ChipSelect accessibilityLabel={t('mobile.groups.home.reason')} options={codes.map((code) => ({ value: code, label: reasonText(code) }))} selected={reason ? [reason] : []} onChange={([next]) => setReason(next ?? null)} />
      {end.isError ? <ProblemBanner error={end.error} fallbackTitle={t('mobile.groups.home.endFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={confirmLabel} disabled={!reason} loading={end.isPending} onPress={() => reason && end.mutate(reason)} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
