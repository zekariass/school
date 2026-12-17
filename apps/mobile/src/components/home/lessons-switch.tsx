import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { useHasGroupEnrolments } from '@/lib/groups/queries';
import { useHasFamilyRequests } from '@/lib/home/queries';

import { SegmentedControl } from '../ui';

type Kind = 'online' | 'home' | 'groups';

const HREF = { online: '/tutor-directory/lessons', home: '/tutor-directory/home-requests', groups: '/tutor-directory/group-enrolments' } as const;

/**
 * "Online lessons | Home requests | Group classes": joins the family's lists. Each page beside the online lessons is offered only once
 * the family has something there (home: at least one request; group: at least one enrolment; both probed once with one row, and a
 * country where home lessons or group classes are off never shows them: the group probe is not repeated while the API says they
 * are off). The page the person is on is always offered, so the way back is one tap. A switch replaces the screen, so Back leaves
 * the area.
 */
export function LessonsSwitch({ active }: { active: Kind }) {
  const kinds = useLessonKinds(active);
  if (!kinds) return null;
  return <SegmentedControl accessibilityLabel={kinds.label} options={kinds.options} value={active} onChange={kinds.onChange} />;
}

/**
 * The same choice as data, for a screen that lays it out itself (My lessons folds it into one row of chips with the child filter):
 * `null` while the family has only online lessons.
 */
export function useLessonKinds(active: Kind): { label: string; options: { value: Kind; label: string }[]; onChange: (next: Kind) => void } | null {
  const t = useTranslations();
  const home = useHasFamilyRequests(true);
  const groups = useHasGroupEnrolments(true);
  const showHome = active === 'home' || home.data === true;
  const showGroups = active === 'groups' || groups.data === true;
  if (!showHome && !showGroups) return null;
  return {
    label: t('mobile.home.switch.label'),
    options: [
      { value: 'online', label: t('mobile.home.switch.online') },
      ...(showHome ? [{ value: 'home' as const, label: t('mobile.home.switch.home') }] : []),
      ...(showGroups ? [{ value: 'groups' as const, label: t('mobile.home.switch.groups') }] : []),
    ],
    onChange: (next) => {
      if (next === active) return;
      router.replace(HREF[next]);
    },
  };
}
