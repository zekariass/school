import { router } from 'expo-router';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePortfolioCapabilities } from '@/lib/portfolio/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, ListRow } from '../ui';

/**
 * The portfolio buttons of a class, for a teacher: capture work (only for the classes the API lists in `captureClassIds`) and
 * the review queue (only when the API says the caller reviews). Nothing shows while the capabilities load or when they fail.
 */
export function ClassPortfolioButtons({ schoolId, classId, asRows = false }: { schoolId: string; classId: string; asRows?: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const caps = usePortfolioCapabilities(schoolId);
  const canCapture = caps.data?.captureClassIds.includes(classId) === true;
  const reviewer = caps.data?.reviewer === true;
  const showcase = caps.data?.fullEnabled === true;
  if (!canCapture && !reviewer && !showcase) return null;
  const capture = () => router.push({ pathname: '/portfolio/capture', params: { classId } });
  const queue = () => router.push({ pathname: '/portfolio/queue/[classId]', params: { classId, schoolId } });
  const feature = () => router.push({ pathname: '/portfolio/showcase', params: { schoolId, classId } });
  if (asRows) {
    return (
      <>
        {canCapture ? <ListRow icon={{ ios: 'photo.badge.plus', android: 'add_photo_alternate', web: 'add_photo_alternate' }} title={t('mobile.portfolio.capture.open')} onPress={capture} /> : null}
        {reviewer ? <ListRow icon={{ ios: 'checkmark.rectangle.stack', android: 'rate_review', web: 'rate_review' }} title={t('mobile.portfolio.queue.open')} onPress={queue} /> : null}
        {showcase ? <ListRow icon={{ ios: 'star.fill', android: 'star', web: 'star' }} title={t('mobile.portfolio.showcase.open')} onPress={feature} /> : null}
      </>
    );
  }
  return (
    <View style={{ gap: spacing[3] }}>
      {canCapture ? <Button variant="secondary" label={t('mobile.portfolio.capture.open')} onPress={capture} /> : null}
      {reviewer ? <Button variant="ghost" label={t('mobile.portfolio.queue.open')} onPress={queue} /> : null}
      {showcase ? <Button variant="ghost" label={t('mobile.portfolio.showcase.open')} onPress={feature} /> : null}
    </View>
  );
}

/** "Add to portfolio" on a student's page in a class: straight to the composer for that student. */
export function CaptureForStudentButton({ schoolId, classId, studentId }: { schoolId: string; classId: string; studentId: string }) {
  const t = useTranslations();
  const caps = usePortfolioCapabilities(schoolId);
  if (caps.data?.captureClassIds.includes(classId) !== true) return null;
  return (
    <Button
      variant="secondary"
      label={t('mobile.portfolio.capture.forStudent')}
      onPress={() => router.push({ pathname: '/portfolio/compose', params: { schoolId, classId, studentId } })}
    />
  );
}
