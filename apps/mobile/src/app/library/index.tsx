import { router } from 'expo-router';
import { useEffect, useState } from 'react';
import { ActivityIndicator, FlatList, Pressable, RefreshControl, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useLocale, useTranslations } from 'use-intl';

import { Chips } from '@/components/feed/chips';
import { ResourceCard } from '@/components/library/resource-card';
import { LibraryState } from '@/components/library/state';
import { Button, EmptyState, Screen, SegmentedControl, Text, TextField } from '@/components/ui';
import { useListWindow } from '@/lib/data-saver/use-data-saver';
import { typeLabel } from '@/lib/library/labels';
import { categoryName, searchTerm } from '@/lib/library/model';
import { useCategories, useLibraryCollections, useLibrarySchools, useResources } from '@/lib/library/queries';
import type { LibraryCapabilities, LibraryCollection } from '@/lib/library/types';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { SCREEN_INSET } from '@/lib/theme/layout';

const ICON = { ios: 'books.vertical', android: 'library_books' } as const;

export default function Library() {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const { schools, capabilities, pending, paused } = useLibrarySchools();
  const [picked, setPicked] = useState<string | null>(null);
  const schoolId = picked ?? schools[0]?.id;
  const caps = schoolId ? capabilities(schoolId) : undefined;

  if (!schoolId || !caps) {
    return (
      <Screen edges={['bottom']}>
        {pending && !paused ? (
          <ActivityIndicator color={colors.primary} />
        ) : paused ? (
          <LibraryState error={null} paused onRetry={() => router.replace('/library')} />
        ) : (
          <EmptyState icon={ICON} title={t('mobile.library.offTitle')} body={t('mobile.library.offBody')} />
        )}
      </Screen>
    );
  }
  return <School key={schoolId} schoolId={schoolId} schools={schools} onSchool={setPicked} capabilities={caps} />;
}

interface SchoolProps {
  schoolId: string;
  schools: { id: string; name: string }[];
  onSchool: (id: string) => void;
  capabilities: LibraryCapabilities;
}

function School({ schoolId, schools, onSchool, capabilities }: SchoolProps) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [tab, setTab] = useState<'resources' | 'collections'>('resources');
  const header = (
    <View style={{ gap: spacing[3] }}>
      {schools.length > 1 ? <Chips accessibilityLabel={t('mobile.library.school')} value={schoolId} onChange={onSchool} chips={schools.map((school) => ({ value: school.id, label: school.name }))} /> : null}
      <SegmentedControl<'resources' | 'collections'>
        accessibilityLabel={t('mobile.library.sections')}
        value={tab}
        onChange={setTab}
        options={[
          { value: 'resources', label: t('mobile.library.resources') },
          { value: 'collections', label: t('mobile.library.collections') },
        ]}
      />
    </View>
  );
  return tab === 'resources' ? <Resources schoolId={schoolId} capabilities={capabilities} header={header} /> : <Collections schoolId={schoolId} header={header} />;
}

function Resources({ schoolId, capabilities, header }: { schoolId: string; capabilities: LibraryCapabilities; header: React.ReactNode }) {
  const t = useTranslations();
  const locale = useLocale();
  const { colors, spacing } = useAppTheme();
  const listWindow = useListWindow({ windowSize: 7, maxToRenderPerBatch: 8 });
  const [text, setText] = useState('');
  const [q, setQ] = useState('');
  const [type, setType] = useState('');
  const [categoryId, setCategoryId] = useState('');
  useEffect(() => {
    const timer = setTimeout(() => setQ(searchTerm(text)), 400);
    return () => clearTimeout(timer);
  }, [text]);
  const categories = useCategories(schoolId);
  const { query, resources } = useResources(schoolId, { q, type, categoryId });
  const filtered = !!(q || type || categoryId);

  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background }}>
      <FlatList
        data={resources}
        keyExtractor={(resource) => resource.id}
        renderItem={({ item }) => <ResourceCard resource={item} />}
        contentContainerStyle={{ flexGrow: 1, padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[3] }}
        keyboardShouldPersistTaps="handled"
        maxToRenderPerBatch={listWindow.maxToRenderPerBatch}
        windowSize={listWindow.windowSize}
        refreshControl={<RefreshControl refreshing={query.isRefetching && !query.isFetchingNextPage} onRefresh={() => void query.refetch()} tintColor={colors.primary} />}
        onEndReached={() => {
          if (query.hasNextPage && !query.isFetchingNextPage) void query.fetchNextPage();
        }}
        ListHeaderComponent={
          <View style={{ gap: spacing[3] }}>
            {header}
            <TextField label={t('mobile.library.search')} value={text} onChangeText={setText} autoCorrect={false} maxLength={100} />
            <Chips accessibilityLabel={t('mobile.library.kind')} value={type} onChange={setType} chips={[{ value: '', label: t('mobile.library.allKinds') }, ...capabilities.resourceTypes.map((code) => ({ value: code, label: t(typeLabel(code)) }))]} />
            {categories.data && categories.data.length > 0 ? (
              <Chips
                accessibilityLabel={t('mobile.library.category')}
                value={categoryId}
                onChange={setCategoryId}
                chips={[{ value: '', label: t('mobile.library.allCategories') }, ...categories.data.map((category) => ({ value: category.id, label: categoryName(category, locale) }))]}
              />
            ) : null}
          </View>
        }
        ListEmptyComponent={
          query.isPending || query.isError ? (
            <LibraryState error={query.error} paused={query.fetchStatus === 'paused'} onRetry={() => void query.refetch()} />
          ) : (
            <EmptyState icon={ICON} title={filtered ? t('mobile.library.noMatchTitle') : t('mobile.library.emptyTitle')} body={filtered ? t('mobile.library.noMatchBody') : t('mobile.library.emptyBody')} />
          )
        }
        ListFooterComponent={query.isFetchingNextPage ? <ActivityIndicator color={colors.primary} /> : undefined}
      />
    </SafeAreaView>
  );
}

function Collections({ schoolId, header }: { schoolId: string; header: React.ReactNode }) {
  const t = useTranslations();
  const { colors, spacing, radiusRoles } = useAppTheme();
  const { query, collections } = useLibraryCollections(schoolId);
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[3] }} refreshControl={<RefreshControl refreshing={query.isRefetching} onRefresh={() => void query.refetch()} tintColor={colors.primary} />}>
      {header}
      {query.isPending || (query.isError && collections.length === 0) ? <LibraryState error={query.error} paused={query.fetchStatus === 'paused'} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && collections.length === 0 ? <EmptyState icon={ICON} title={t('mobile.library.noCollectionsTitle')} body={t('mobile.library.noCollectionsBody')} /> : null}
      {collections.map((collection: LibraryCollection) => (
        <Pressable
          key={collection.id}
          accessibilityRole="button"
          accessibilityLabel={collection.title}
          onPress={() => router.push({ pathname: '/library/collection/[collectionId]', params: { collectionId: collection.id, schoolId } })}
          style={({ pressed }) => ({ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: pressed ? colors.muted : colors.card })}>
          <Text variant="heading">{collection.title}</Text>
          <Text variant="caption">{t('mobile.library.count', { count: collection.resourceCount })}</Text>
        </Pressable>
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.library.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </Screen>
  );
}
