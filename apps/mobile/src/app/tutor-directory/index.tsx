import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { SearchFilters } from '@/components/tutor-directory/search-filters';
import { Failure, NeedsConnection, NothingHere } from '@/components/tutor-directory/states';
import { TutorCard } from '@/components/tutor-directory/tutor-card';
import { Button, Card, EmptyState, Screen, Text } from '@/components/ui';
import { FACTOR_LABEL } from '@/lib/tutor-directory/labels';
import { isGone, knownFactors, type SearchParams } from '@/lib/tutor-directory/model';
import { useCountries, useTutorSearch } from '@/lib/tutor-directory/queries';
import type { DirectoryCapabilities, SearchOrdering } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

const ICON = { ios: 'magnifyingglass', android: 'search' } as const;

/** "Find a tutor": the verified, listed tutors the API lets this person see. */
export default function FindTutor() {
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{(capabilities) => <Search capabilities={capabilities} />}</DirectoryGate>
    </Screen>
  );
}

function Search({ capabilities }: { capabilities: DirectoryCapabilities }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const countries = useCountries();
  const currency = countries.data?.find((country) => country.code === capabilities.countryCode)?.currency;
  const [params, setParams] = useState<SearchParams>({});
  const results = useTutorSearch(params, capabilities.maxPageSize);
  const pages = results.data?.pages ?? [];
  const cards = pages.flatMap((page) => page.items ?? []);
  const retry = () => void results.refetch();

  if (results.isError && isGone(results.error)) return <NothingHere />;

  return (
    <View style={{ gap: spacing[4] }}>
      <ScreenBand title={t('tutorDirectory.title')} subtitle={t('tutorDirectory.subtitle')} icon={ICON} />
      <SearchFilters
        currency={currency}
        onSearch={(next) => {
          // The same search again asks again only after a failure: searches are counted.
          if (JSON.stringify(next) === JSON.stringify(params)) {
            if (results.isError) retry();
          } else setParams(next);
        }}
      />
      <Ordering ordering={pages[0]?.ordering ?? capabilities.ordering} />
      <View accessibilityLabel={t('tutorDirectory.results')} style={{ gap: spacing[3] }}>
        {cards.map((card) => (
          <TutorCard key={card.tutorId} card={card} />
        ))}
        {results.isError ? <Failure error={results.error} fallback={t('tutorDirectory.searchFailed')} onRetry={cards.length ? () => void results.fetchNextPage() : retry} /> : null}
        {results.isPending && !results.isError ? results.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} /> : null}
        {results.data && cards.length === 0 && !results.isError ? <EmptyState icon={ICON} title={t('tutorDirectory.results')} body={t('tutorDirectory.empty')} /> : null}
        {results.hasNextPage && !results.isError ? <Button variant="ghost" label={t('mobile.tutorDirectory.more')} loading={results.isFetchingNextPage} onPress={() => void results.fetchNextPage()} /> : null}
      </View>
    </View>
  );
}

/** How results are ordered: the factors the API answered with, in its order. */
function Ordering({ ordering }: { ordering: SearchOrdering | undefined }) {
  const t = useTranslations();
  const factors = knownFactors(ordering);
  if (factors.length === 0) return null;
  return (
    <Card>
      <Text variant="label">{t('tutorDirectory.ordering.title')}</Text>
      {factors.map((factor, index) => (
        <Text key={factor} variant="caption">{`${index + 1}. ${t(FACTOR_LABEL[factor])}`}</Text>
      ))}
      {ordering?.paidPlacement === false ? <Text variant="caption">{t('tutorDirectory.ordering.noPaidPlacement')}</Text> : null}
    </Card>
  );
}
