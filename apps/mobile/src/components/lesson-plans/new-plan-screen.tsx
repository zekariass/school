import { useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { Stack, router, usePreventRemove } from 'expo-router';
import { useRef, useState } from 'react';
import { Alert, KeyboardAvoidingView, Platform, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useLocale, useTranslations } from 'use-intl';

import { ChoiceField, type Choice } from '@/components/calendar/choice-sheet';
import { Stepper } from '@/components/calendar/stepper';
import { Chips } from '@/components/feed/chips';
import { Button, Card, EmptyState, Text, TextField } from '@/components/ui';
import { ApiRequestError, problemOf } from '@/lib/api-error';
import { addDays } from '@/lib/calendar/civil';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { localDateIn } from '@/lib/attendance/dates';
import { keyAfterFailure, keyFor, type SubmitKey } from '@/lib/feed/composer';
import {
  afterClassChange,
  afterLevelChange,
  afterSubjectChange,
  buildCreateBody,
  chosenTemplate,
  classChoices,
  initialNewPlan,
  mondayOf,
  newPlanProblems,
  parentChoices,
  parentLevel,
  subjectChoices,
  weekOf,
  type NewPlanProblem,
  type NewPlanState,
} from '@/lib/lesson-plans/create';
import { LEVEL_LABEL, NEW_PLAN_PROBLEM_LABEL } from '@/lib/lesson-plans/labels';
import { LIMITS, classifyFailure, pickLabel } from '@/lib/lesson-plans/model';
import { replacePlan, useMyPlanClasses, useParentPlans, usePlanPeriods, usePlanSubjects, usePlanTemplates } from '@/lib/lesson-plans/queries';
import { createPlan } from '@/lib/lesson-plans/requests';
import type { LessonPlanLevel } from '@/lib/lesson-plans/types';
import { SCREEN_INSET } from '@/lib/theme/layout';
import { useAppTheme } from '@/lib/theme/theme-provider';

const LEVELS: readonly LessonPlanLevel[] = ['ANNUAL', 'TERM', 'WEEKLY', 'DAILY'];

/**
 * A new plan (`/lesson-plans/new?schoolId=`): the level, class, subject, title, the day or week its level takes, an optional plan
 * one level up and the format, as on the web. What is written in the sections comes next, on the plan's own screen. The choices
 * are exactly what the API lists (the classes the person teaches, never as an assistant); the API decides again on the create and
 * its sentence is shown. The title and choices live in this screen's state only (never a route, storage or a log). One
 * `Idempotency-Key` is kept while the same body is retried and a new one is made for a different body (`keyFor`).
 */
export function NewPlanScreen({ schoolId }: { schoolId: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  if (!schoolId) {
    return (
      <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET, justifyContent: 'center' }}>
        <EmptyState icon={{ ios: 'list.clipboard', android: 'assignment' }} title={t('mobile.lessonPlans.plan.notFoundTitle')} body={t('mobile.lessonPlans.plan.notFoundBody')}>
          <Button label={t('common.back')} onPress={() => (router.canGoBack() ? router.back() : router.replace('/lesson-plans'))} />
        </EmptyState>
      </SafeAreaView>
    );
  }
  return <NewPlanForm schoolId={schoolId} />;
}

function NewPlanForm({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const locale = useLocale();
  const { colors, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const formatDate = useFormatCivilDate();
  const zone = usePlaceOfSchool(schoolId)?.timeZone ?? 'UTC';
  // "Today" is the school's day, never the phone's.
  const [state, setState] = useState<NewPlanState>(() => initialNewPlan(localDateIn(zone, Date.now())));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [saved, setSaved] = useState(false);
  const submitKey = useRef<SubmitKey | null>(null);
  const set = (next: NewPlanState) => setState(next);

  const classes = useMyPlanClasses(schoolId);
  const subjects = usePlanSubjects(schoolId);
  const offered = classChoices(classes.data);
  const chosenClass = offered.find((c) => c.id === state.classId);
  const classSubjects = subjectChoices(chosenClass, subjects.data);
  const periods = usePlanPeriods(schoolId, state.planLevel === 'TERM' ? chosenClass?.academicYearId : undefined);
  const up = parentLevel(state.planLevel);
  const parents = useParentPlans(schoolId, up, state.classId, state.subjectId);
  const templates = usePlanTemplates(schoolId, state.planLevel);
  const template = chosenTemplate(templates.data, state.templateId);
  const week = state.planLevel === 'WEEKLY' ? weekOf(state.weekDate) : null;

  const problems = newPlanProblems(state);
  const problemOf1 = (...which: NewPlanProblem[]): string | undefined => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? t(NEW_PLAN_PROBLEM_LABEL[found], { max: LIMITS.title }) : undefined;
  };

  // Typed text is never lost by leaving the screen silently.
  usePreventRemove(!saved && state.title.trim() !== '', ({ repeat }) => {
    Alert.alert(t('mobile.lessonPlans.editor.discardTitle'), t('mobile.lessonPlans.newPlan.discardBody'), [
      { text: t('mobile.lessonPlans.editor.keepEditing'), style: 'cancel' },
      { text: t('mobile.lessonPlans.editor.discard'), style: 'destructive', onPress: repeat },
    ]);
  });

  async function create() {
    if (busy) return;
    if (problems.length > 0) {
      setShowProblems(true);
      return;
    }
    const body = buildCreateBody(state);
    submitKey.current = keyFor(submitKey.current, { schoolId, body }, randomUUID);
    const key = submitKey.current;
    setBusy(true);
    setError(null);
    try {
      const created = await createPlan(schoolId, body, key.key);
      submitKey.current = null;
      await replacePlan(queryClient, schoolId, created);
      setSaved(true);
      router.replace({ pathname: '/lesson-plans/[planId]', params: { planId: created.plan.id, schoolId } });
    } catch (failure) {
      const status = failure instanceof ApiRequestError ? failure.status : undefined;
      submitKey.current = keyAfterFailure(key, status);
      setError(classifyFailure(failure) === 'offline' ? t('mobile.lessonPlans.offline.body') : (problemOf(failure)?.detail ?? t('mobile.lessonPlans.newPlan.failed')));
    } finally {
      setBusy(false);
    }
  }

  const classOptions: Choice[] = offered.map((c) => ({ id: c.id, label: c.name }));
  const subjectOptions: Choice[] = classSubjects.map((s) => ({ id: s.id, label: s.name }));
  const parentOptions: Choice[] = [{ id: '', label: t('mobile.lessonPlans.newPlan.noParent') }, ...parentChoices(parents.data?.items).map((p) => ({ id: p.id, label: p.title }))];
  const templateOptions: Choice[] = (templates.data ?? []).map((tpl) => ({
    id: tpl.id,
    label: tpl.sample ? t('mobile.lessonPlans.newPlan.sampleOption', { name: pickLabel(tpl.name, locale) }) : pickLabel(tpl.name, locale),
  }));

  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background }}>
      <Stack.Screen options={{ title: t('mobile.lessonPlans.newPlan.title') }} />
      <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : undefined} style={{ flex: 1 }}>
        <ScrollView contentContainerStyle={{ padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[4] }} keyboardShouldPersistTaps="handled">
          <Text>{t('mobile.lessonPlans.newPlan.help')}</Text>
          <Chips<LessonPlanLevel>
            accessibilityLabel={t('mobile.lessonPlans.newPlan.level')}
            chips={LEVELS.map((value) => ({ value, label: t(LEVEL_LABEL[value]) }))}
            value={state.planLevel}
            onChange={(level) => set(afterLevelChange(state, level))}
          />
          <ChoiceField
            label={t('mobile.lessonPlans.newPlan.class')}
            choices={classOptions}
            value={state.classId || null}
            onChange={(id) => set(afterClassChange(state, id))}
            emptyText={t('mobile.lessonPlans.newPlan.noClasses')}
            loading={classes.isPending}
            error={problemOf1('classRequired')}
          />
          <ChoiceField
            label={t('mobile.lessonPlans.newPlan.subject')}
            choices={subjectOptions}
            value={state.subjectId || null}
            onChange={(id) => set(afterSubjectChange(state, id))}
            emptyText={t('mobile.lessonPlans.newPlan.noSubjects')}
            loading={!!chosenClass && subjects.isPending}
            disabled={!chosenClass}
            error={problemOf1('subjectRequired')}
          />
          <TextField
            label={t('mobile.lessonPlans.newPlan.planTitle')}
            value={state.title}
            onChangeText={(title) => set({ ...state, title })}
            autoCorrect={false}
            error={problemOf1('titleRequired', 'titleTooLong')}
          />

          {state.planLevel === 'TERM' ? (
            <ChoiceField
              label={t('mobile.lessonPlans.newPlan.term')}
              choices={(periods.data ?? []).map((p) => ({ id: p.id, label: p.name }))}
              value={state.academicPeriodId || null}
              onChange={(id) => set({ ...state, academicPeriodId: id })}
              emptyText={t('mobile.lessonPlans.newPlan.noTerms')}
              loading={!!chosenClass && periods.isPending}
              disabled={!chosenClass}
              error={problemOf1('periodRequired')}
            />
          ) : null}
          {state.planLevel === 'WEEKLY' && week ? (
            <Stepper
              label={t('mobile.lessonPlans.newPlan.week')}
              value={t('mobile.lessonPlans.newPlan.weekRange', { from: formatDate(week.from), to: formatDate(week.to) })}
              labels={{ smallBack: t('mobile.lessonPlans.newPlan.backWeek'), smallForward: t('mobile.lessonPlans.newPlan.forwardWeek') }}
              onStep={(direction) => set({ ...state, weekDate: mondayOf(addDays(week.from, direction * 7)) })}
              error={problemOf1('weekRequired')}
            />
          ) : null}
          {state.planLevel === 'DAILY' ? (
            <Stepper
              label={t('mobile.lessonPlans.newPlan.date')}
              value={formatDate(state.planDate)}
              labels={{
                smallBack: t('mobile.lessonPlans.newPlan.backDay'),
                smallForward: t('mobile.lessonPlans.newPlan.forwardDay'),
                largeBack: t('mobile.lessonPlans.newPlan.backWeek'),
                largeForward: t('mobile.lessonPlans.newPlan.forwardWeek'),
              }}
              onStep={(direction, size) => set({ ...state, planDate: addDays(state.planDate, direction * (size === 2 ? 7 : 1)) })}
              error={problemOf1('dateRequired')}
            />
          ) : null}

          {up ? (
            <ChoiceField
              label={t('mobile.lessonPlans.newPlan.parent', { level: t(LEVEL_LABEL[up]) })}
              choices={parentOptions}
              value={state.parentPlanId}
              onChange={(id) => set({ ...state, parentPlanId: id })}
              emptyText={t('mobile.lessonPlans.newPlan.noParent')}
              loading={parents.isPending && parents.fetchStatus !== 'idle'}
              disabled={!state.classId || !state.subjectId}
            />
          ) : null}

          {templates.data && templates.data.length === 0 ? (
            <Card accessibilityRole="summary">
              <Text>{t('mobile.lessonPlans.newPlan.noTemplate')}</Text>
            </Card>
          ) : (
            <ChoiceField
              label={t('mobile.lessonPlans.newPlan.template')}
              choices={templateOptions}
              value={template?.id ?? null}
              onChange={(id) => set({ ...state, templateId: id })}
              emptyText={t('mobile.lessonPlans.newPlan.templateLoading')}
              loading={templates.isPending}
            />
          )}
          {template?.sample ? (
            <Card accessibilityRole="summary">
              <Text>{t('mobile.lessonPlans.sample.notice')}</Text>
            </Card>
          ) : null}

          {error ? (
            <Text tone="destructive" accessibilityLiveRegion="polite">
              {error}
            </Text>
          ) : null}
          <View style={{ gap: spacing[2] }}>
            <Button label={t('mobile.lessonPlans.newPlan.create')} loading={busy} onPress={() => void create()} />
            <Button variant="ghost" label={t('common.cancel')} onPress={() => (router.canGoBack() ? router.back() : router.replace('/lesson-plans'))} />
          </View>
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}
