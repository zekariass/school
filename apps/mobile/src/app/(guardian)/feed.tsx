import { useQueries } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useMemo, useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { FeedAnnouncementCard } from '@/components/feed/announcement-card';
import { FeedHeader } from '@/components/feed/feed-header';
import { FeedList } from '@/components/feed/feed-list';
import { FeedTabs } from '@/components/feed/feed-tabs';
import { StoryStrip } from '@/components/feed/story-strip';
import { EmptyState, Fab, Sheet, Text } from '@/components/ui';
import { useMyChildren } from '@/lib/family/queries';
import { guardianHeader } from '@/lib/feed/header';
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
  // The class names of the children, for each post's header (from the person's own list of children).
  const classNames = useMemo(
    () => Object.fromEntries(kids.flatMap((kid) => kid.schools.flatMap((school) => school.classes.map((cls) => [cls.classId, cls.name] as const)))),
    [kids],
  );
  const [sharing, setSharing] = useState(false);
  const share = (target: Target) => {
    setSharing(false);
    router.push({ pathname: '/feed/compose', params: { kind: 'contribution', schoolId: target.schoolId, classId: target.classId } });
  };

  // The child switcher takes the place of the class switcher: the title is the child (or "All children") with their school above.
  const text = guardianHeader(kids, studentId);
  const band = (
    <>
      <FeedHeader
        eyebrow={text.eyebrow}
        title={text.title ?? t('mobile.feed.allChildren')}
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
        {canShare.length > 0 ? <MyPostsLink targets={canShare} /> : null}
      </View>
    ) : null;

  return (
    <View style={{ flex: 1 }}>
      <FeedList
        query={feed.query}
        posts={feed.posts}
        band={band}
        header={header}
        classNames={classNames}
        withFab={canShare.length > 0}
        edges={[]}
        onRefresh={() => Promise.all([stories.refetch(), children.refetch()])}
        empty={
          tab === 'FEED'
            ? { icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' }, title: t('mobile.feed.empty.homeTitle'), body: t('mobile.feed.empty.homeBody') }
            : { icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' }, title: t(TAB_EMPTY_KEY[tab].title), body: t(TAB_EMPTY_KEY[tab].body) }
        }
      />
      {canShare.length > 0 ? (
        <Fab label={t('mobile.feed.contribute.action')} onPress={() => (canShare.length === 1 ? share(canShare[0]!) : setSharing(true))} />
      ) : null}
      <Sheet visible={sharing} onClose={() => setSharing(false)} title={t('mobile.feed.contribute.pickClass')}>
        {canShare.map((target) => (
          <SheetRow key={target.classId} label={target.label} onPress={() => share(target)} />
        ))}
      </Sheet>
    </View>
  );
}

/**
 * "My posts" as a small link: a family contribution waits for a teacher, and the contributor follows it there. With several
 * schools the parent picks which.
 */
function MyPostsLink({ targets }: { targets: Target[] }) {
  const t = useTranslations();
  const { minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(false);
  const schools = [...new Map(targets.map((target) => [target.schoolId, target])).values()];
  const mine = (target: Target) => {
    setOpen(false);
    router.push({ pathname: '/feed/my-posts', params: { schoolId: target.schoolId } });
  };
  return (
    <>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('mobile.feed.myPosts.title')}
        onPress={() => (schools.length === 1 ? mine(schools[0]!) : setOpen(true))}
        style={{ minHeight: minTouchTarget, justifyContent: 'center', alignSelf: 'flex-end' }}>
        <Text variant="label" tone="primary">
          {t('mobile.feed.myPosts.title')}
        </Text>
      </Pressable>
      <Sheet visible={open} onClose={() => setOpen(false)} title={t('mobile.feed.approvals.pickSchool')}>
        {schools.map((target) => (
          <SheetRow key={target.schoolId} label={target.schoolName} onPress={() => mine(target)} />
        ))}
      </Sheet>
    </>
  );
}

function SheetRow({ label, onPress }: { label: string; onPress: () => void }) {
  const { colors, minTouchTarget, radii } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({ pressed }) => ({ minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: 12, borderRadius: radii.lg, backgroundColor: pressed ? colors.muted : 'transparent' })}>
      <Text variant="label">{label}</Text>
    </Pressable>
  );
}
