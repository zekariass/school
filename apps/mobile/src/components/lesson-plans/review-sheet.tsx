import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { DECISION_LABEL } from '@/lib/lesson-plans/labels';
import { LIMITS, classifyFailure, reviewProblem } from '@/lib/lesson-plans/model';
import { replacePlan } from '@/lib/lesson-plans/queries';
import { reviewPlan } from '@/lib/lesson-plans/requests';
import type { LessonPlan, LessonPlanDecision } from '@/lib/lesson-plans/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Chips } from '../feed/chips';
import { Button, Sheet, Text, TextField } from '../ui';

const DECISIONS: readonly LessonPlanDecision[] = ['APPROVED', 'CHANGES_REQUESTED'];

/**
 * A reviewer decides a submitted plan: approve it, or ask for changes with a comment. The decision names the revision the
 * reviewer read (`plan.plan.revision` of the plan on screen, which is not re-read behind their back); if the author has made a
 * newer one the API answers 409 and the sheet says so and offers to read the newer revision. The comment stays in the sheet's
 * state only: never a route, storage, a notification or a log. Shown only when the plan's own `actions.canReview` says so.
 */
export function ReviewSheet({ schoolId, plan, visible, onClose, onStale }: { schoolId: string; plan: LessonPlan; visible: boolean; onClose: () => void; onStale: () => void }) {
  return (
    <Sheet visible={visible} onClose={onClose}>
      {visible ? <ReviewBody key={`${plan.plan.id}-${plan.plan.revision}`} schoolId={schoolId} plan={plan} onClose={onClose} onStale={onStale} /> : null}
    </Sheet>
  );
}

function ReviewBody({ schoolId, plan, onClose, onStale }: { schoolId: string; plan: LessonPlan; onClose: () => void; onStale: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const [decision, setDecision] = useState<LessonPlanDecision>('APPROVED');
  const [comment, setComment] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [stale, setStale] = useState(false);
  const [busy, setBusy] = useState(false);
  const [showProblem, setShowProblem] = useState(false);
  const problem = reviewProblem(decision, comment);

  async function send() {
    if (busy) return;
    if (problem) {
      setShowProblem(true);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const text = comment.trim();
      const result = await reviewPlan(schoolId, plan.plan.id, { decision, revision: plan.plan.revision, ...(text ? { comment: text } : {}) });
      await replacePlan(queryClient, schoolId, result);
      onClose();
    } catch (failure) {
      const kind = classifyFailure(failure);
      if (kind === 'revisionChanged') setStale(true);
      setError(kind === 'offline' ? t('mobile.lessonPlans.review.offline') : (problemOf(failure)?.detail ?? t('mobile.lessonPlans.review.failed')));
    } finally {
      setBusy(false);
    }
  }

  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="heading">{t('mobile.lessonPlans.review.title')}</Text>
      <Text variant="caption">{t('mobile.lessonPlans.review.revision', { number: plan.plan.revision })}</Text>
      <Chips<LessonPlanDecision>
        accessibilityLabel={t('mobile.lessonPlans.review.title')}
        value={decision}
        onChange={(value) => {
          setDecision(value);
          setError(null);
        }}
        chips={DECISIONS.map((value) => ({ value, label: t(DECISION_LABEL[value]) }))}
      />
      <TextField
        label={decision === 'CHANGES_REQUESTED' ? t('mobile.lessonPlans.review.commentRequired') : t('mobile.lessonPlans.review.comment')}
        hint={t('mobile.lessonPlans.review.commentHint', { max: LIMITS.comment })}
        error={showProblem && problem ? t(problem === 'commentRequired' ? 'mobile.lessonPlans.review.commentMissing' : 'mobile.lessonPlans.review.commentTooLong', { max: LIMITS.comment }) : undefined}
        value={comment}
        onChangeText={setComment}
        multiline
        style={{ minHeight: 88, textAlignVertical: 'top' }}
      />
      {error ? (
        <Text tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      <View style={{ gap: spacing[2] }}>
        {stale ? (
          <Button label={t('mobile.lessonPlans.review.readNewer')} onPress={() => { onStale(); onClose(); }} />
        ) : (
          <Button variant={decision === 'CHANGES_REQUESTED' ? 'destructive' : 'primary'} label={t('mobile.lessonPlans.review.send')} loading={busy} onPress={() => void send()} />
        )}
        <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
      </View>
    </View>
  );
}
