import { useRef, useState, type ComponentRef } from 'react';
import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { ActivityIndicator, Pressable, TextInput, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { DirectoryHero } from '@/components/tutor-directory/hero';
import { SearchFilters } from '@/components/tutor-directory/search-filters';
import { Failure, NeedsConnection, NothingHere } from '@/components/tutor-directory/states';
import { TutorList } from '@/components/tutor-directory/tutor-card';
import { TutoringPage } from '@/components/tutoring/tutoring-page';
import { Button, Card, EmptyState, Text } from '@/components/ui';
import { FACTOR_LABEL } from '@/lib/tutor-directory/labels';
import { isGone, knownFactors, lessonLengths, type SearchParams } from '@/lib/tutor-directory/model';
import { useCountries, useTutorSearch } from '@/lib/tutor-directory/queries';
import type { DirectoryCapabilities, SearchOrdering } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

const ICON = { ios: 'magnifyingglass', android: 'search' } as const;

/** "Find a tutor": the verified, listed tutors the API lets this person see. */
export default function FindTutor() {
  return <TutoringPage active="find">{(capabilities) => <Search capabilities={capabilities} />}</TutoringPage>;
}

function Search({ capabilities }: { capabilities: DirectoryCapabilities }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const countries = useCountries();
  const currency = countries.data?.find((country) => country.code === capabilities.countryCode)?.currency;
  const [params, setParams] = useState<SearchParams>({});
  // The filters keep their draft inside `SearchFilters`; a new key starts them empty ("Clear filters" of the empty state).
  const [filtersKey, setFiltersKey] = useState(0);
  const filtered = Object.keys(params).length > 0;
  const results = useTutorSearch(params, capabilities.maxPageSize);
  const pages = results.data?.pages ?? [];
  const cards = pages.flatMap((page) => page.items ?? []);
  const retry = () => void results.refetch();
  const words = useRef<ComponentRef<typeof TextInput>>(null);

  if (results.isError && isGone(results.error)) return <NothingHere />;

  return (
    <View style={{ gap: spacing[4] }}>
      <DirectoryHero onFind={() => words.current?.focus()} />
      <SearchFilters
        key={filtersKey}
        inputRef={words}
        currency={currency}
        lengths={lessonLengths(capabilities)}
        onSearch={(next) => {
          // The same search again asks again only after a failure: searches are counted.
          if (JSON.stringify(next) === JSON.stringify(params)) {
            if (results.isError) retry();
          } else setParams(next);
        }}
      />
      <Ordering ordering={pages[0]?.ordering ?? capabilities.ordering} />
      <View style={{ gap: spacing[3] }}>
        <TutorList cards={cards} label={t('mobile.tutoring.find.results')} />
        {results.isError ? <Failure error={results.error} fallback={t('tutorDirectory.searchFailed')} onRetry={cards.length ? () => void results.fetchNextPage() : retry} /> : null}
        {results.isPending && !results.isError ? results.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} /> : null}
        {results.data && cards.length === 0 && !results.isError ? (
          <EmptyState icon={ICON} title={t('mobile.tutoring.find.emptyTitle')} body={t(filtered ? 'mobile.tutoring.find.emptyFiltered' : 'mobile.tutoring.find.empty')}>
            {filtered ? (
              <Button
                variant="secondary"
                label={t('mobile.tutoring.filters.reset')}
                onPress={() => {
                  setFiltersKey((key) => key + 1);
                  setParams({});
                }}
              />
            ) : null}
          </EmptyState>
        ) : null}
        {results.hasNextPage && !results.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={results.isFetchingNextPage} onPress={() => void results.fetchNextPage()} /> : null}
        <Button variant="secondary" label={t('mobile.tutoring.tabs.groups')} onPress={() => router.replace('/tutor-directory/group-classes')} />
      </View>
    </View>
  );
}

/**
 * How results are ordered: the factors the API answered with, in its order, folded under one line so the results come first. The
 * line says it in the API's words when opened; nothing about the order is hidden, only collapsed.
 */
function Ordering({ ordering }: { ordering: SearchOrdering | undefined }) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(false);
  const factors = knownFactors(ordering);
  if (factors.length === 0) return null;
  return (
    <View style={{ gap: spacing[2] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityState={{ expanded: open }}
        onPress={() => setOpen((value) => !value)}
        style={{ minHeight: minTouchTarget, flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: 'info.circle', android: 'info', web: 'info' } as SymbolViewProps['name']} size={18} tintColor={colors.brand} />
        </View>
        <Text variant="label" tone="primary" style={{ flex: 1 }}>
          {t('tutorDirectory.ordering.title')}
        </Text>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: open ? 'chevron.up' : 'chevron.down', android: open ? 'expand_less' : 'expand_more', web: 'expand_more' } as SymbolViewProps['name']} size={14} tintColor={colors.brand} />
        </View>
      </Pressable>
      {open ? (
        <Card>
          {factors.map((factor, index) => (
            <Text key={factor} variant="caption">{`${index + 1}. ${t(FACTOR_LABEL[factor])}`}</Text>
          ))}
          {ordering?.paidPlacement === false ? <Text variant="caption">{t('tutorDirectory.ordering.noPaidPlacement')}</Text> : null}
        </Card>
      ) : null}
    </View>
  );
}
