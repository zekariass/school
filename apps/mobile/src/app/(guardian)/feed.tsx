import { useQueries } from '@tanstack/react-query';
import { router } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useMemo, useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { FeedAnnouncementCard } from '@/components/feed/announcement-card';
import { FeedHeader } from '@/components/feed/feed-header';
import { FeedList } from '@/components/feed/feed-list';
import { FeedTabs } from '@/components/feed/feed-tabs';
import { StoryStrip } from '@/components/feed/story-strip';
import { EmptyState, Sheet, Text } from '@/components/ui';
import { useMyChildren } from '@/lib/family/queries';
import { guardianHeader, guardianSchool } from '@/lib/feed/header';
import { FEED_GC_MS, capabilitiesKey } from '@/lib/feed/keys';
import { DEFAULT_FEED_TAB, TAB_EMPTY_KEY, type FeedTab } from '@/lib/feed/tabs';
import { useHomeFeed, useHomeStories } from '@/lib/feed/queries';
import { fetchCapabilities } from '@/lib/feed/requests';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The parent's home feed: what the classes and the school of their children shared, across children and schools, with a child
 * filter and the stories on top. The API shows only what each link allows and hides photos whose consent is not granted
 * right now; a family contribution goes to a teacher first ("waiting for the teacher").
 */
export default function GuardianFeedTab() {
  const t = useTranslations();
  const { preview } = useSession();
  if (preview) {
    return <EmptyState icon={{ ios: 'photo.on.rectangle.angled', android: 'photo_library' }} title={t('mobile.feed.tab')} body={t('mobile.feed.empty.homeBody')} />;
  }
  return <HomeFeed />;
}

type Target = { schoolId: string; schoolName: string; classId: string; label: string };

function HomeFeed() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const children = useMyChildren();
  const [child, setChild] = useState<string>('all');
  const [tab, setTab] = useState<FeedTab>(DEFAULT_FEED_TAB);
  const studentId = child === 'all' ? null : child;
  const feed = useHomeFeed(studentId, tab);
  const stories = useHomeStories(studentId);

  const kids = useMemo(() => children.data?.children ?? [], [children.data]);
  const targets: Target[] = useMemo(() => {
    const found = new Map<string, Target>();
    for (const kid of kids) {
      if (studentId && kid.studentId !== studentId) continue;
      for (const school of kid.schools) {
        for (const cls of school.classes) found.set(cls.classId, { schoolId: school.schoolId, schoolName: school.schoolName, classId: cls.classId, label: `${cls.name} · ${school.schoolName}` });
      }
    }
    return [...found.values()];
  }, [kids, studentId]);

  const capabilities = useQueries({
    queries: targets.map((target) => ({
      queryKey: capabilitiesKey(target.schoolId, target.classId),
      queryFn: () => fetchCapabilities(target.schoolId, target.classId),
      staleTime: 2 * 60_000,
      gcTime: FEED_GC_MS,
      retry: false,
    })),
  });
  const canShare = targets.filter((_, index) => capabilities[index]?.data?.canContribute);

  // The child switcher takes the place of the class switcher: the title is the child (or "All children") with their school above.
  const text = guardianHeader(kids, studentId);
  const band = (
    <>
      <FeedHeader
        eyebrow={text.eyebrow}
        title={text.title ?? t('mobile.feed.allChildren')}
        schoolName={guardianSchool(kids, studentId)}
        insetTop
        switcher={
          kids.length > 1
            ? {
                label: t('mobile.feed.childFilter'),
                value: child,
                onChange: setChild,
                options: [{ value: 'all', label: t('mobile.feed.allChildren') }, ...kids.map((kid) => ({ value: kid.studentId, label: kid.givenName }))],
              }
            : undefined
        }
      />
      <FeedTabs value={tab} onChange={setTab} />
    </>
  );

  const header =
    tab === 'FEED' ? (
      <View style={{ gap: spacing[3] }}>
        <FeedAnnouncementCard schoolId={null} />
        <StoryStrip stories={stories.data} loading={stories.isPending} />
        {canShare.length > 0 ? <ShareButton targets={canShare} /> : null}
      </View>
    ) : null;

  return (
    <FeedList
      query={feed.query}
      posts={feed.posts}
      band={band}
      header={header}
      edges={[]}
      onRefresh={() => Promise.all([stories.refetch(), children.refetch()])}
      empty={
        tab === 'FEED'
          ? { icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' }, title: t('mobile.feed.empty.homeTitle'), body: t('mobile.feed.empty.homeBody') }
          : { icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' }, title: t(TAB_EMPTY_KEY[tab].title), body: t(TAB_EMPTY_KEY[tab].body) }
      }
    />
  );
}

/**
 * "Share with the class" as one slim bar and "My posts" as a small link beside it: with one class (or school) they go straight on;
 * with several the parent picks which.
 * A family contribution waits for a teacher, and the contributor follows it in My posts.
 */
function ShareButton({ targets }: { targets: Target[] }) {
  const t = useTranslations();
  const { colors, minTouchTarget, radii, radiusRoles, spacing } = useAppTheme();
  const [open, setOpen] = useState<'share' | 'mine' | null>(null);
  const schools = [...new Map(targets.map((target) => [target.schoolId, target])).values()];
  const share = (target: Target) => {
    setOpen(null);
    router.push({ pathname: '/feed/compose', params: { kind: 'contribution', schoolId: target.schoolId, classId: target.classId } });
  };
  const mine = (target: Target) => {
    setOpen(null);
    router.push({ pathname: '/feed/my-posts', params: { schoolId: target.schoolId } });
  };
  const options = open === 'mine' ? schools : targets;
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('mobile.feed.contribute.action')}
        onPress={() => (targets.length === 1 ? share(targets[0]!) : setOpen('share'))}
        style={({ pressed }) => ({
          flex: 1,
          minHeight: minTouchTarget,
          flexDirection: 'row',
          alignItems: 'center',
          gap: spacing[2],
          paddingHorizontal: spacing[4],
          borderRadius: radiusRoles.control,
          borderWidth: 1.5,
          borderColor: colors.borderStrong,
          backgroundColor: pressed ? colors.pressed : colors.raised,
        })}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: 'square.and.pencil', android: 'edit', web: 'edit' }} size={18} tintColor={colors.brand} />
        </View>
        <Text variant="caption" numberOfLines={1} style={{ flex: 1 }}>
          {t('mobile.feed.contribute.action')}
        </Text>
      </Pressable>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('mobile.feed.myPosts.title')}
        onPress={() => (schools.length === 1 ? mine(schools[0]!) : setOpen('mine'))}
        hitSlop={4}
        style={{ minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: spacing[2] }}>
        <Text variant="label" tone="primary">
          {t('mobile.feed.myPosts.title')}
        </Text>
      </Pressable>
      <Sheet visible={open !== null} onClose={() => setOpen(null)} title={open === 'mine' ? t('mobile.feed.approvals.pickSchool') : t('mobile.feed.contribute.pickClass')}>
        {options.map((target) => (
          <Pressable
            key={open === 'mine' ? target.schoolId : target.classId}
            accessibilityRole="button"
            accessibilityLabel={open === 'mine' ? target.schoolName : target.label}
            onPress={() => (open === 'mine' ? mine(target) : share(target))}
            style={({ pressed }) => ({ minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: 12, borderRadius: radii.lg, backgroundColor: pressed ? colors.muted : 'transparent' })}>
            <Text variant="label">{open === 'mine' ? target.schoolName : target.label}</Text>
          </Pressable>
        ))}
      </Sheet>
    </View>
  );
}
