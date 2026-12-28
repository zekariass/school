import { useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { type Edge } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { classComposeKinds } from '@/lib/feed/compose-entry';
import { classHeader, schoolHeader } from '@/lib/feed/header';
import { FEED_ROOT } from '@/lib/feed/keys';
import { useClassFeed, useClassStories, useFeedCapabilities, useSchoolFeed, useSchoolStories } from '@/lib/feed/queries';
import { DEFAULT_FEED_TAB, TAB_EMPTY_KEY, type FeedTab } from '@/lib/feed/tabs';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, ButtonRow, Fab, Sheet } from '../ui';

import { FeedAnnouncementCard } from './announcement-card';
import { FeedHeader, type HeaderSwitcher } from './feed-header';
import { FeedList } from './feed-list';
import { FeedTabs } from './feed-tabs';
import { StoryStrip } from './story-strip';

/** What the band above a class or school feed shows (the names come from the caller's lists; the API is not asked again). */
export interface FeedChromeProps {
  schoolName?: string | undefined;
  /** A class feed: the class name. Ignored by the school feed. */
  className?: string | undefined;
  /** The title as a dropdown (another class, or the school's feed). */
  switcher?: HeaderSwitcher | undefined;
  /** Tab screens have no native header: the band reaches under the status bar. */
  insetTop?: boolean;
  edges?: readonly Edge[];
}

/**
 * A class's feed with its header band, tabs, announcement, stories and the actions the API says the caller has (post, story,
 * contribute, my posts, approvals). Used by the class feed route (teachers) and the student feed tab. Every tab is a filter the
 * API applies (Feed, Photos, Activities, Achievements): the posts shown are exactly what it answered.
 */
export function ClassFeed({ schoolId, classId, schoolName, className, switcher, insetTop = false, edges = ['bottom'] }: { schoolId: string; classId: string } & FeedChromeProps) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [choosing, setChoosing] = useState(false);
  const queryClient = useQueryClient();
  const [tab, setTab] = useState<FeedTab>(DEFAULT_FEED_TAB);
  const caps = useFeedCapabilities(schoolId, classId);
  const feed = useClassFeed(schoolId, classId, tab);
  const stories = useClassStories(schoolId, classId);
  const can = caps.data;
  const text = classHeader(schoolName, className);

  const compose = (kind: 'post' | 'story' | 'contribution') => router.push({ pathname: '/feed/compose', params: { kind, schoolId, classId } });

  const band = (
    <>
      <FeedHeader eyebrow={text.eyebrow} title={text.title ?? t('mobile.feed.classFeedTitle')} switcher={switcher} insetTop={insetTop} />
      <FeedTabs value={tab} onChange={setTab} />
    </>
  );

  const header =
    tab === 'FEED' ? (
      <View style={{ gap: spacing[4] }}>
        <FeedAnnouncementCard schoolId={schoolId} />
        <StoryStrip stories={stories.data} loading={stories.isPending} onAdd={can?.canPost ? () => compose('story') : undefined} />
        {can?.canPost || can?.canContribute || can?.canModerate ? (
          <ButtonRow gap={spacing[2]}>
            <Button variant="ghost" label={t('mobile.feed.myPosts.title')} onPress={() => router.push({ pathname: '/feed/my-posts', params: { schoolId, classId } })} />
            {can?.canModerate ? (
              <Button variant="ghost" label={t('mobile.feed.approvals.title')} onPress={() => router.push({ pathname: '/feed/approvals', params: { schoolId, classId } })} />
            ) : null}
          </ButtonRow>
        ) : null}
      </View>
    ) : null;

  const kinds = classComposeKinds(can);
  return (
    <View style={{ flex: 1 }}>
      <FeedList
        query={feed.query}
        posts={feed.posts}
        band={band}
        header={header}
        classNames={className ? { [classId]: className } : undefined}
        withFab={kinds.length > 0}
        translationEnabled={can?.translationEnabled ?? false}
        timeZone={can?.timeZone}
        edges={edges}
        onRefresh={() => Promise.all([stories.refetch(), caps.refetch(), queryClient.invalidateQueries({ queryKey: [FEED_ROOT, 'stories'] })])}
        empty={
          tab === 'FEED'
            ? {
                icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' },
                title: t('mobile.feed.empty.classTitle'),
                body: can?.canPost ? t('mobile.feed.empty.classBodyTeacher') : t('mobile.feed.empty.classBody'),
              }
            : { icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' }, title: t(TAB_EMPTY_KEY[tab].title), body: t(TAB_EMPTY_KEY[tab].body) }
        }
      />
      {kinds.length > 0 ? (
        <Fab
          label={t(kinds[0] === 'post' ? 'mobile.feed.newPost' : 'mobile.feed.contribute.action')}
          onPress={() => (kinds.length === 1 ? compose(kinds[0]!) : setChoosing(true))}
        />
      ) : null}
      <Sheet visible={choosing} onClose={() => setChoosing(false)} title={t('mobile.feed.newPost')}>
        {kinds.map((kind) => (
          <Button
            key={kind}
            variant={kind === 'post' ? 'primary' : 'secondary'}
            label={t(kind === 'post' ? 'mobile.feed.newPost' : 'mobile.feed.contribute.action')}
            onPress={() => {
              setChoosing(false);
              compose(kind);
            }}
          />
        ))}
      </Sheet>
    </View>
  );
}

/** The school-wide feed: header band, tabs, stories and posts for the members of the school, and the school-wide composer for those allowed. */
export function SchoolFeed({ schoolId, schoolName, switcher, insetTop = false, edges = ['bottom'] }: { schoolId: string } & Omit<FeedChromeProps, 'className'>) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [tab, setTab] = useState<FeedTab>(DEFAULT_FEED_TAB);
  const caps = useFeedCapabilities(schoolId, null);
  const feed = useSchoolFeed(schoolId, tab);
  const stories = useSchoolStories(schoolId);
  const can = caps.data;
  const text = schoolHeader(schoolName);
  const compose = (kind: 'post' | 'story') => router.push({ pathname: '/feed/compose', params: { kind, schoolId } });

  const band = (
    <>
      <FeedHeader eyebrow={text.eyebrow} title={text.title ?? t('mobile.feed.schoolFeedTitle')} switcher={switcher} insetTop={insetTop} />
      <FeedTabs value={tab} onChange={setTab} />
    </>
  );

  const header =
    tab === 'FEED' ? (
      <View style={{ gap: spacing[4] }}>
        <FeedAnnouncementCard schoolId={schoolId} />
        <StoryStrip stories={stories.data} loading={stories.isPending} onAdd={can?.canPostSchoolWide ? () => compose('story') : undefined} />
        {can?.canPostSchoolWide ? (
          <Button variant="ghost" label={t('mobile.feed.myPosts.title')} onPress={() => router.push({ pathname: '/feed/my-posts', params: { schoolId } })} />
        ) : null}
      </View>
    ) : null;

  return (
    <View style={{ flex: 1 }}>
      <FeedList
        query={feed.query}
        posts={feed.posts}
        band={band}
        header={header}
        withFab={!!can?.canPostSchoolWide}
        translationEnabled={can?.translationEnabled ?? false}
        timeZone={can?.timeZone}
        edges={edges}
        onRefresh={() => Promise.all([stories.refetch(), caps.refetch()])}
        empty={
          tab === 'FEED'
            ? { icon: { ios: 'building.2', android: 'school' }, title: t('mobile.feed.empty.schoolTitle'), body: t('mobile.feed.empty.schoolBody') }
            : { icon: { ios: 'building.2', android: 'school' }, title: t(TAB_EMPTY_KEY[tab].title), body: t(TAB_EMPTY_KEY[tab].body) }
        }
      />
      {can?.canPostSchoolWide ? <Fab label={t('mobile.feed.newSchoolPost')} onPress={() => compose('post')} /> : null}
    </View>
  );
}
