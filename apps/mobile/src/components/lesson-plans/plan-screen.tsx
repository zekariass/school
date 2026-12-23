import { useQueryClient } from '@tanstack/react-query';
import { Stack, router, usePreventRemove } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Alert, RefreshControl, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useLocale, useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { Button, Card, EmptyState, Notice, SectionLabel, Text } from '@/components/ui';
import { ApiRequestError, problemOf } from '@/lib/api-error';
import { useFormatCivilDate, useFormatInstant } from '@/lib/calendar/use-format-instant';
import { shouldLookUpSchools } from '@/lib/feed/notification-school';
import { LEVEL_LABEL } from '@/lib/lesson-plans/labels';
import {
  buildOverwriteBody,
  buildUpdateBody,
  classifyFailure,
  contentProblems,
  formFromContent,
  missingRequired,
  pickLabel,
  planWhen,
  problemSections,
  startsNewRevision,
  type ContentState,
} from '@/lib/lesson-plans/model';
import { forgetPlan, replacePlan, usePlan, usePlanAnywhere } from '@/lib/lesson-plans/queries';
import { archivePlan, deletePlan, fetchPlan, submitPlan, updatePlan } from '@/lib/lesson-plans/requests';
import { sharePlanPdf } from '@/lib/lesson-plans/share';
import { devicePlanShareDeps } from '@/lib/lesson-plans/share-device';
import type { LessonPlan } from '@/lib/lesson-plans/types';
import { SCREEN_INSET } from '@/lib/theme/layout';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { PlanContent } from './plan-content';
import { PlanEditor } from './plan-editor';
import { ReviewSheet } from './review-sheet';
import { PlanStatusBadge } from './status-badge';

/**
 * One lesson plan in full. Opened from the list or from a notification (`/lesson-plans/{id}`: the school comes with the
 * notification, and without it the caller's schools are asked in turn). Every button comes from the plan's own `actions`, which
 * the API computed for this viewer; a status, a revision or a format is shown as the API sent it, never worked out here.
 */
export function PlanScreen({ planId, schoolId: schoolParam }: { planId: string; schoolId: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const direct = usePlan(schoolParam, planId);
  const lookup = shouldLookUpSchools(schoolParam, direct.error);
  const anywhere = usePlanAnywhere(planId, undefined, lookup);
  const plan = direct.data ?? anywhere.data?.value;
  const schoolId = direct.data ? schoolParam : anywhere.data?.schoolId;

  if (!plan || !schoolId) {
    const pending = lookup ? anywhere.isPending || anywhere.fetchStatus === 'idle' : direct.isPending;
    const paused = lookup ? anywhere.fetchStatus === 'paused' : direct.fetchStatus === 'paused';
    const failure = lookup ? anywhere.error : direct.error;
    const missing = (failure instanceof ApiRequestError && (failure.status === 404 || failure.status === 403)) || (lookup && anywhere.isSuccess);
    const transport = failure instanceof ApiRequestError && failure.status === undefined && failure.problem === undefined;
    const retry = () => void (lookup ? anywhere.refetch() : direct.refetch());
    return (
      <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET, justifyContent: 'center' }}>
        <Stack.Screen options={{ title: t('mobile.lessonPlans.plan.title') }} />
        {paused || transport ? (
          <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.lessonPlans.offline.title')} body={t('mobile.lessonPlans.offline.body')}>
            <Button variant="ghost" label={t('common.retry')} onPress={retry} />
          </EmptyState>
        ) : pending && !failure ? (
          <ActivityIndicator color={colors.primary} />
        ) : failure && !missing ? (
          <ProblemBanner error={failure} fallbackTitle={t('mobile.lessonPlans.loadFailed.title')} fallbackBody={t('mobile.lessonPlans.loadFailed.body')} onRetry={retry} />
        ) : (
          <EmptyState icon={{ ios: 'list.clipboard', android: 'assignment' }} title={t('mobile.lessonPlans.plan.notFoundTitle')} body={t('mobile.lessonPlans.plan.notFoundBody')}>
            <Button label={t('common.back')} onPress={() => (router.canGoBack() ? router.back() : router.replace('/'))} />
          </EmptyState>
        )}
      </SafeAreaView>
    );
  }
  return <PlanBody plan={plan} schoolId={schoolId} />;
}

type Conflict = { newer: LessonPlan } | null;

function PlanBody({ plan, schoolId }: { plan: LessonPlan; schoolId: string }) {
  const t = useTranslations();
  const locale = useLocale();
  const { colors, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const formatDate = useFormatCivilDate();
  const formatInstant = useFormatInstant();
  const [editing, setEditing] = useState<ContentState | null>(null);
  const [showProblems, setShowProblems] = useState(false);
  const [flagged, setFlagged] = useState<string[]>([]);
  const [conflict, setConflict] = useState<Conflict>(null);
  const [reviewing, setReviewing] = useState(false);
  const [busy, setBusy] = useState<'save' | 'submit' | 'archive' | 'delete' | 'print' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const summary = plan.plan;
  const fields = plan.template.fields;
  const can = plan.actions;
  const when = planWhen(summary);
  const missing = missingRequired(fields, plan.content).map((field) => field.key);

  // Typed text is never lost by leaving the screen silently.
  const dirty = editing !== null && buildUpdateBody(fields, editing, plan) !== null;
  const [guard, setGuard] = useState(true);
  usePreventRemove(dirty && guard, ({ repeat }) => {
    Alert.alert(t('mobile.lessonPlans.editor.discardTitle'), t('mobile.lessonPlans.editor.discardBody'), [
      { text: t('mobile.lessonPlans.editor.keepEditing'), style: 'cancel' },
      {
        text: t('mobile.lessonPlans.editor.discard'),
        style: 'destructive',
        onPress: () => {
          setGuard(false);
          repeat();
        },
      },
    ]);
  });

  async function reload() {
    setRefreshing(true);
    try {
      const fresh = await fetchPlan(schoolId, summary.id);
      await replacePlan(queryClient, schoolId, fresh);
    } catch (failure) {
      setError(classifyFailure(failure) === 'offline' ? t('mobile.lessonPlans.offline.body') : (problemOf(failure)?.detail ?? t('mobile.lessonPlans.actionFailed')));
    } finally {
      setRefreshing(false);
    }
  }

  function startEdit() {
    const begin = () => {
      setError(null);
      setFlagged([]);
      setShowProblems(false);
      setConflict(null);
      setGuard(true);
      setEditing(formFromContent(fields, plan.content));
    };
    if (!startsNewRevision(summary.status)) return begin();
    Alert.alert(t('mobile.lessonPlans.newRevision.title'), summary.status === 'SUBMITTED' ? t('mobile.lessonPlans.newRevision.submitted') : t('mobile.lessonPlans.newRevision.decided'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.lessonPlans.newRevision.confirm'), onPress: begin },
    ]);
  }

  function failureText(failure: unknown, fallback: string): string {
    return classifyFailure(failure) === 'offline' ? t('mobile.lessonPlans.offline.body') : (problemOf(failure)?.detail ?? fallback);
  }

  async function save(overwrite?: LessonPlan) {
    if (!editing || busy) return;
    if (Object.keys(contentProblems(fields, editing)).length > 0) {
      setShowProblems(true);
      return;
    }
    const body = overwrite ? buildOverwriteBody(fields, editing, overwrite.version) : buildUpdateBody(fields, editing, plan);
    if (!body) {
      setEditing(null);
      return;
    }
    setBusy('save');
    setError(null);
    setFlagged([]);
    try {
      const result = await updatePlan(schoolId, summary.id, body);
      await replacePlan(queryClient, schoolId, result);
      setConflict(null);
      setEditing(null);
    } catch (failure) {
      if (classifyFailure(failure) === 'versionConflict') {
        try {
          setConflict({ newer: await fetchPlan(schoolId, summary.id) });
        } catch {
          setError(failureText(failure, t('mobile.lessonPlans.editor.saveFailed')));
        }
      } else {
        setFlagged(problemSections(failure));
        setError(failureText(failure, t('mobile.lessonPlans.editor.saveFailed')));
      }
    } finally {
      setBusy(null);
    }
  }

  async function submit() {
    if (busy) return;
    setBusy('submit');
    setError(null);
    setFlagged([]);
    try {
      await replacePlan(queryClient, schoolId, await submitPlan(schoolId, summary.id));
    } catch (failure) {
      setFlagged(problemSections(failure));
      setError(failureText(failure, t('mobile.lessonPlans.submit.failed')));
    } finally {
      setBusy(null);
    }
  }

  function confirmSubmit() {
    Alert.alert(t('mobile.lessonPlans.submit.title'), t('mobile.lessonPlans.submit.body'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.lessonPlans.submit.confirm'), onPress: () => void submit() },
    ]);
  }

  function confirmArchive() {
    Alert.alert(t('mobile.lessonPlans.archive.title'), t('mobile.lessonPlans.archive.body'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.lessonPlans.archive.confirm'), style: 'destructive', onPress: () => void archive() },
    ]);
  }

  async function archive() {
    if (busy) return;
    setBusy('archive');
    setError(null);
    setFlagged([]);
    try {
      await replacePlan(queryClient, schoolId, await archivePlan(schoolId, summary.id));
    } catch (failure) {
      setError(failureText(failure, t('mobile.lessonPlans.archive.failed')));
    } finally {
      setBusy(null);
    }
  }

  function confirmDelete() {
    Alert.alert(t('mobile.lessonPlans.delete.title'), t('mobile.lessonPlans.delete.body'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.lessonPlans.delete.confirm'), style: 'destructive', onPress: () => void remove() },
    ]);
  }

  async function remove() {
    if (busy) return;
    setBusy('delete');
    setError(null);
    try {
      await deletePlan(schoolId, summary.id);
      // leave first: the plan's own query goes next and must not be asked for again by this screen
      if (router.canGoBack()) router.back();
      else router.replace('/lesson-plans');
      void forgetPlan(queryClient, schoolId, summary.id);
    } catch (failure) {
      setError(failureText(failure, t('mobile.lessonPlans.delete.failed')));
      setBusy(null);
    }
  }

  /** The PDF goes to the system's share sheet (print, save to Files, send) and is removed from the phone's cache afterwards. */
  async function printPlan() {
    if (busy) return;
    setBusy('print');
    setError(null);
    try {
      const outcome = await sharePlanPdf(schoolId, summary.id, locale, devicePlanShareDeps(t('mobile.lessonPlans.print.shareTitle')));
      if (outcome === 'unavailable') setError(t('mobile.lessonPlans.print.unavailable'));
    } catch (failure) {
      setError(failureText(failure, t('mobile.lessonPlans.print.failed')));
    } finally {
      setBusy(null);
    }
  }

  const facts = [
    t(LEVEL_LABEL[summary.planLevel]),
    summary.className,
    summary.subjectName,
    when ? (when.kind === 'week' ? t('mobile.lessonPlans.weekOf', { date: formatDate(when.date) }) : formatDate(when.date)) : null,
    summary.ownerName ? t('mobile.lessonPlans.by', { name: summary.ownerName }) : null,
  ].filter((fact): fact is string => !!fact);

  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background }}>
      <Stack.Screen options={{ title: t('mobile.lessonPlans.plan.title') }} />
      <ScrollView
        contentContainerStyle={{ padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[4] }}
        keyboardShouldPersistTaps="handled"
        refreshControl={editing ? undefined : <RefreshControl refreshing={refreshing} onRefresh={() => void reload()} tintColor={colors.primary} />}>
        <View style={{ gap: spacing[2] }}>
          <Text variant="title">{summary.title}</Text>
          <Text variant="caption">{facts.join(' · ')}</Text>
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: spacing[2] }}>
            <PlanStatusBadge status={summary.status} />
            <Text variant="caption">{t('mobile.lessonPlans.revision', { number: summary.revision })}</Text>
            <Text variant="caption">{t('mobile.lessonPlans.updated', { time: formatInstant(summary.updatedAt) })}</Text>
          </View>
          <Text variant="caption">{t('mobile.lessonPlans.format', { name: pickLabel(plan.template.name, locale) })}</Text>
          {plan.template.sample ? (
            <Notice tone="info" accessibilityRole="summary">
              {t('mobile.lessonPlans.sample.notice')}
            </Notice>
          ) : null}
        </View>

        {error ? (
          <Notice tone="danger" accessibilityLiveRegion="polite">
            {error}
          </Notice>
        ) : null}

        {conflict ? (
          <Card accessibilityRole="alert" style={{ gap: spacing[3], borderWidth: 1.5, borderColor: colors.warning }}>
            <Text variant="heading">{t('mobile.lessonPlans.conflict.title')}</Text>
            <Text>{t('mobile.lessonPlans.conflict.body')}</Text>
            <Button label={t('mobile.lessonPlans.conflict.keepMine')} loading={busy === 'save'} onPress={() => void save(conflict.newer)} />
            <Button
              variant="ghost"
              label={t('mobile.lessonPlans.conflict.useNewer')}
              onPress={() => {
                void replacePlan(queryClient, schoolId, conflict.newer);
                setConflict(null);
                setEditing(null);
              }}
            />
          </Card>
        ) : null}

        {editing ? (
          <>
            <Card>
              <Text variant="caption">{t('mobile.lessonPlans.editor.learnerNote')}</Text>
            </Card>
            <PlanEditor fields={fields} state={editing} onChange={setEditing} flagged={flagged} showProblems={showProblems} />
            <View style={{ gap: spacing[2] }}>
              <Button label={t('mobile.lessonPlans.editor.save')} loading={busy === 'save'} onPress={() => void save()} />
              <Button
                variant="ghost"
                label={t('common.cancel')}
                onPress={() => {
                  setEditing(null);
                  setConflict(null);
                  setError(null);
                  setFlagged([]);
                }}
              />
            </View>
          </>
        ) : (
          <>
            {can.canSubmit && missing.length > 0 ? (
              <Text accessibilityLiveRegion="polite">
                {t('mobile.lessonPlans.submit.missing', { sections: fields.filter((f) => missing.includes(f.key)).map((f) => pickLabel(f.label, locale)).join(', ') })}
              </Text>
            ) : null}
            <PlanContent fields={fields} content={plan.content} missing={flagged.length > 0 ? flagged : can.canSubmit ? missing : []} />
            <Reviews plan={plan} />
            <View style={{ gap: spacing[2] }}>
              {can.canEdit ? <Button variant="secondary" label={t('mobile.lessonPlans.edit')} onPress={startEdit} /> : null}
              {can.canSubmit ? <Button label={t('mobile.lessonPlans.submit.action')} loading={busy === 'submit'} onPress={confirmSubmit} /> : null}
              {can.canReview ? <Button label={t('mobile.lessonPlans.review.open')} onPress={() => setReviewing(true)} /> : null}
              <Button variant="secondary" label={t('mobile.lessonPlans.print.action')} loading={busy === 'print'} onPress={() => void printPlan()} />
              {can.canArchive ? <Button variant="ghost" label={t('mobile.lessonPlans.archive.action')} loading={busy === 'archive'} onPress={confirmArchive} /> : null}
              {can.canDelete ? <Button variant="ghost" label={t('mobile.lessonPlans.delete.action')} loading={busy === 'delete'} onPress={confirmDelete} /> : null}
            </View>
          </>
        )}
      </ScrollView>
      <ReviewSheet schoolId={schoolId} plan={plan} visible={reviewing} onClose={() => setReviewing(false)} onStale={() => void reload()} />
    </SafeAreaView>
  );
}

/** The decisions on the plan, newest first, exactly as the API sent them (the reviewer's comment is plain text). */
function Reviews({ plan }: { plan: LessonPlan }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const formatInstant = useFormatInstant();
  if (plan.reviews.length === 0) return null;
  const ordered = [...plan.reviews].sort((a, b) => b.decidedAt.localeCompare(a.decidedAt));
  return (
    <View style={{ gap: spacing[2] }}>
      <SectionLabel label={t('mobile.lessonPlans.history.title')} />
      {ordered.map((review) => (
        <Card key={review.id} style={{ gap: spacing[1] }}>
          <Text variant="label">
            {review.decision === 'APPROVED' ? t('mobile.lessonPlans.status.approved') : t('mobile.lessonPlans.status.changesRequested')}
            {' · '}
            {t('mobile.lessonPlans.revision', { number: review.revision })}
          </Text>
          <Text variant="caption">{[review.reviewerName, formatInstant(review.decidedAt)].filter(Boolean).join(' · ')}</Text>
          {review.comment ? <Text>{review.comment}</Text> : null}
        </Card>
      ))}
    </View>
  );
}
