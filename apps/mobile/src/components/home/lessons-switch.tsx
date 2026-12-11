import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { useHasFamilyRequests } from '@/lib/home/queries';

import { SegmentedControl } from '../ui';

/**
 * "Online lessons | Home requests": joins the two lists of the family. On My lessons it appears only when the family has at least
 * one home request (probed once with one row), so a country with home lessons off never shows it; on the home requests list it is
 * always there, so the way back is one tap. A switch replaces the screen, so Back leaves the area.
 */
export function LessonsSwitch({ active }: { active: 'online' | 'home' }) {
  const t = useTranslations();
  const probe = useHasFamilyRequests(active === 'online');
  if (active === 'online' && probe.data !== true) return null;
  return (
    <SegmentedControl
      accessibilityLabel={t('mobile.home.switch.label')}
      options={[
        { value: 'online', label: t('mobile.home.switch.online') },
        { value: 'home', label: t('mobile.home.switch.home') },
      ]}
      value={active}
      onChange={(next) => {
        if (next === active) return;
        router.replace(next === 'home' ? '/tutor-directory/home-requests' : '/tutor-directory/lessons');
      }}
    />
  );
}
