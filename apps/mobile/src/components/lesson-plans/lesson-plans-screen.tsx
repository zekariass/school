import { router } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { ActivityIndicator, Pressable, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, EmptyState, Screen, SegmentedControl, Text } from '@/components/ui';
import { isTransportFailure } from '@/lib/api-error';
import { useFormatCivilDate, useFormatInstant } from '@/lib/calendar/use-format-instant';
import { EMPTY_LABEL, LEVEL_LABEL, SCOPE_LABEL } from '@/lib/lesson-plans/labels';
import { plansScopes, planWhen } from '@/lib/lesson-plans/model';
import { useLessonPlanSchools, usePlans } from '@/lib/lesson-plans/queries';
import type { LessonPlanSummary, PlansScope } from '@/lib/lesson-plans/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { PlanStatusBadge } from './status-badge';

/**
 * The teacher's lesson plans: their own, and the queue of submitted plans they may decide, each exactly as the API lists it
 * (nothing is filtered here). Only schools whose capabilities say lesson planning is on and useful to this person are offered.
 * The phone makes one plan at a time ("New plan", only when the capabilities say the person writes plans); "plan this week" from the
 * timetable is the web's. It opens, edits, submits, decides, archives, deletes and prints them. Kept in memory only.
 */
export function LessonPlansScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { schools, pending } = useLessonPlanSchools();
  const [pickedSchool, setPickedSchool] = useState<string | null>(null);
  const [pickedScope, setPickedScope] = useState<PlansScope | null>(null);
  const school = schools.find((candidate) => candidate.id === pickedSchool) ?? schools[0];
  const scopes = plansScopes(school?.capabilities);
  const scope = scopes.find((candidate) => candidate === pickedScope) ?? scopes[0];
  const { query, plans } = usePlans(school?.id, scope ?? 'MINE');
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await query.refetch();
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand
        title={t('mobile.lessonPlans.title')}
        subtitle={schools.length > 1 && school ? school.name : t('mobile.lessonPlans.subtitle')}
        icon={{ ios: 'list.clipboard.fill', android: 'assignment' }}
      />
      {pending && schools.length === 0 ? (
        <View style={{ paddingVertical: spacing[8] }}>
          <ActivityIndicator color={colors.primary} />
        </View>
      ) : !school || !scope ? (
        <EmptyState icon={{ ios: 'list.clipboard', android: 'assignment' }} title={t('mobile.lessonPlans.unavailable.title')} body={t('mobile.lessonPlans.unavailable.body')} />
      ) : (
        <>
          {schools.length > 1 ? (
            <Chips
              accessibilityLabel={t('mobile.lessonPlans.school.label')}
              chips={schools.map((option) => ({ value: option.id, label: option.name }))}
              value={school.id}
              onChange={(value) => {
                setPickedSchool(value);
                setPickedScope(null);
              }}
            />
          ) : null}
          {scopes.length > 1 ? (
            <SegmentedControl<PlansScope>
              accessibilityLabel={t('mobile.lessonPlans.scope.label')}
              options={scopes.map((value) => ({ value, label: t(SCOPE_LABEL[value]) }))}
              value={scope}
              onChange={setPickedScope}
            />
          ) : null}
          {school.capabilities.canCreate ? (
            <Button label={t('mobile.lessonPlans.newPlan.action')} onPress={() => router.push({ pathname: '/lesson-plans/new', params: { schoolId: school.id } })} />
          ) : null}
          <PlanList scope={scope} schoolId={school.id} plans={plans} query={query} />
        </>
      )}
    </Screen>
  );
}

function PlanList({ scope, schoolId, plans, query }: { scope: PlansScope; schoolId: string; plans: LessonPlanSummary[]; query: ReturnType<typeof usePlans>['query'] }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  if (query.isPending && plans.length === 0) {
    return query.fetchStatus === 'paused' ? (
      <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.lessonPlans.offline.title')} body={t('mobile.lessonPlans.offline.body')}>
        <Button variant="ghost" label={t('common.retry')} onPress={() => void query.refetch()} />
      </EmptyState>
    ) : (
      <View style={{ paddingVertical: spacing[6] }}>
        <ActivityIndicator color={colors.primary} />
      </View>
    );
  }
  if (query.isError && plans.length === 0) {
    if (isTransportFailure(query.error)) {
      return (
        <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.lessonPlans.offline.title')} body={t('mobile.lessonPlans.offline.body')}>
          <Button variant="ghost" label={t('common.retry')} onPress={() => void query.refetch()} />
        </EmptyState>
      );
    }
    return (
      <ProblemBanner
        error={query.error}
        fallbackTitle={t('mobile.lessonPlans.loadFailed.title')}
        fallbackBody={t('mobile.lessonPlans.loadFailed.body')}
        onRetry={() => void query.refetch()}
      />
    );
  }
  if (plans.length === 0) {
    return <EmptyState icon={{ ios: 'list.clipboard', android: 'assignment' }} title={t('mobile.lessonPlans.empty.title')} body={t(EMPTY_LABEL[scope])} />;
  }
  return (
    <View style={{ gap: spacing[3] }}>
      {plans.map((plan) => (
        <PlanRow key={plan.id} plan={plan} schoolId={schoolId} showOwner={scope !== 'MINE'} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.lessonPlans.loadMore')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function PlanRow({ plan, schoolId, showOwner }: { plan: LessonPlanSummary; schoolId: string; showOwner: boolean }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const edge = plan.status === 'APPROVED' ? colors.success : plan.status === 'CHANGES_REQUESTED' ? colors.destructive : plan.status === 'SUBMITTED' ? colors.warning : 'transparent';
  const formatDate = useFormatCivilDate();
  const formatInstant = useFormatInstant();
  const when = planWhen(plan);
  const facts = [
    t(LEVEL_LABEL[plan.planLevel]),
    plan.className,
    plan.subjectName,
    when ? (when.kind === 'week' ? t('mobile.lessonPlans.weekOf', { date: formatDate(when.date) }) : formatDate(when.date)) : null,
    showOwner && plan.ownerName ? t('mobile.lessonPlans.by', { name: plan.ownerName }) : null,
  ].filter((fact): fact is string => !!fact);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[plan.title, ...facts].join(', ')}
      onPress={() => router.push({ pathname: '/lesson-plans/[planId]', params: { planId: plan.id, schoolId } })}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        minHeight: minTouchTarget + 16,
        overflow: 'hidden',
        borderRadius: radiusRoles.card,
        backgroundColor: pressed ? colors.pressed : colors.card,
        borderWidth: 1,
        borderColor: colors.border,
      })}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ alignSelf: 'stretch', width: 4, backgroundColor: edge }} />
      <View style={{ flex: 1, gap: spacing[2], padding: spacing[4] }}>
        <Text variant="heading">{plan.title}</Text>
        <Text variant="caption">{facts.join(' · ')}</Text>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: spacing[2] }}>
          <PlanStatusBadge status={plan.status} />
          {plan.revision > 1 ? <Text variant="caption">{t('mobile.lessonPlans.revision', { number: plan.revision })}</Text> : null}
          <Text variant="caption">{t('mobile.lessonPlans.updated', { time: formatInstant(plan.updatedAt) })}</Text>
        </View>
      </View>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ paddingEnd: spacing[3] }}>
        <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' }} size={14} tintColor={colors.tertiaryForeground} />
      </View>
    </Pressable>
  );
}
