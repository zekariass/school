import { useState } from 'react';
import { ActivityIndicator, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { EMPTY_GROUP_FILTERS, activeGroupFilters, isGroupsDisabled, toGroupParams, type GroupFilterDraft } from '@/lib/groups/rules';
import { useGroupSearch } from '@/lib/groups/queries';
import type { AgeGroup, GroupSearchParams } from '@/lib/groups/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL } from '@/lib/tutor-directory/labels';
import { localName } from '@/lib/tutor-directory/model';
import { useCountries, useCurriculum } from '@/lib/tutor-directory/queries';
import type { DirectoryCapabilities } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure, NeedsConnection } from '../tutor-directory/states';
import { ChipSelect } from '../tutoring/chips';
import { ActiveFilters, RemovableChip } from '../tutoring/removable-chip';
import { Button, EmptyState } from '../ui';

import { GroupClassCard } from './group-class-card';
import { GroupFilters } from './group-filters';

const ICON = { ios: 'person.3.fill', android: 'groups' } as const;
/** The subject chips above the results. */
const CHIP_LIMIT = 12;

/**
 * "Group classes": search words, subject chips, a filter sheet and the cards of the classes that take enrolments now, as the API
 * lists them (relevance, then a daily rotation: never money; no total, no rating). Filters live in this component's state only (never
 * a route, storage or a title) and a search is asked for with the button or a subject chip: the API counts searches. The API's 403
 * `tutoring.group_classes_disabled` is "not open in your country yet".
 */
export function GroupClassesView({ capabilities }: { capabilities: DirectoryCapabilities }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const countries = useCountries();
  const currency = countries.data?.find((country) => country.code === capabilities.countryCode)?.currency;
  const [draft, setDraft] = useState<GroupFilterDraft>(EMPTY_GROUP_FILTERS);
  const [params, setParams] = useState<GroupSearchParams>({});
  const curriculum = useCurriculum();
  const results = useGroupSearch(params, capabilities.maxPageSize);
  const cards = results.data?.pages.flatMap((page) => page.items ?? []) ?? [];
  const off = results.isError && isGroupsDisabled(results.error);
  const filtered = Object.keys(params).length > 0;
  const retry = () => void results.refetch();

  const subjects = (curriculum.data?.subjects ?? []).flatMap((subject) => (subject.id ? [{ id: subject.id, name: localName(subject.name, locale) || subject.code || subject.id }] : [])).slice(0, CHIP_LIMIT);
  const subjectName = subjects.find((subject) => subject.id === draft.subjectId)?.name;

  const search = (next: GroupSearchParams, nextDraft: GroupFilterDraft) => {
    setDraft(nextDraft);
    // The same search again asks again only when the last try failed: searches are counted.
    if (JSON.stringify(next) === JSON.stringify(params)) {
      if (results.isError) retry();
    } else setParams(next);
  };
  const apply = (patch: Partial<GroupFilterDraft>) => {
    const next = { ...draft, ...patch };
    search(toGroupParams(next, currency), next);
  };

  return (
    <View style={{ gap: spacing[4] }}>
      <GroupFilters draft={draft} onDraft={setDraft} currency={currency} onSearch={search} />
      {subjects.length > 0 ? (
        <ScrollView horizontal showsHorizontalScrollIndicator={false} style={{ flexGrow: 0 }} contentContainerStyle={{ paddingVertical: 2 }}>
          <ChipSelect
            accessibilityLabel={t('mobile.groups.list.subjects')}
            options={[{ value: '', label: t('mobile.groups.list.all') }, ...subjects.map((subject) => ({ value: subject.id, label: subject.name }))]}
            selected={[draft.subjectId]}
            onChange={([subjectId]) => apply({ subjectId: subjectId ?? '', levelId: '' })}
          />
        </ScrollView>
      ) : null}
      {activeGroupFilters(draft) > 0 && filtered ? (
        <ActiveFilters label={t('mobile.groups.list.activeFilters')}>
          {draft.subjectId && subjectName ? <RemovableChip label={subjectName} onRemove={() => apply({ subjectId: '', levelId: '' })} /> : null}
          {draft.tutorId ? <RemovableChip label={t('mobile.groups.list.tutorChip', { name: draft.tutorName })} onRemove={() => apply({ tutorId: '', tutorName: '' })} /> : null}
          {draft.ageGroup ? <RemovableChip label={t(AGE_LABEL[draft.ageGroup as AgeGroup])} onRemove={() => apply({ ageGroup: '' })} /> : null}
          {draft.atHome ? <RemovableChip label={t('mobile.groups.home.filter.chip')} onRemove={() => apply({ atHome: false })} /> : null}
          {draft.seatsAvailable ? <RemovableChip label={t('mobile.groups.filters.seats')} onRemove={() => apply({ seatsAvailable: false })} /> : null}
        </ActiveFilters>
      ) : null}
      <View accessibilityLabel={t('mobile.groups.list.results')} style={{ gap: spacing[3] }}>
        {cards.map((card) => (
          <GroupClassCard key={card.id} card={card} onOnlyTutor={(tutor) => apply({ tutorId: tutor.id, tutorName: tutor.name })} />
        ))}
        {off ? <EmptyState icon={ICON} title={t('mobile.groups.list.offTitle')} body={t('mobile.groups.list.off')} /> : null}
        {results.isError && !off ? <Failure error={results.error} fallback={t('mobile.groups.list.loadFailed')} onRetry={cards.length ? () => void results.fetchNextPage() : retry} /> : null}
        {results.isPending && !results.isError ? results.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} /> : null}
        {results.data && cards.length === 0 && !results.isError ? (
          <EmptyState icon={ICON} title={t('mobile.groups.list.emptyTitle')} body={t(filtered ? 'mobile.groups.list.emptyFiltered' : 'mobile.groups.list.empty')}>
            {filtered ? <Button variant="ghost" label={t('mobile.groups.list.reset')} onPress={() => search({}, EMPTY_GROUP_FILTERS)} /> : null}
          </EmptyState>
        ) : null}
        {results.hasNextPage && !results.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={results.isFetchingNextPage} onPress={() => void results.fetchNextPage()} /> : null}
      </View>
    </View>
  );
}
