import { ActivityIndicator } from 'react-native';

import { isHomeClass } from '@/lib/groups/places';
import { useGroupClass } from '@/lib/groups/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { NeedsConnection } from '../tutor-directory/states';

import { EnrolView } from './enrol-view';
import { RequestPlaceView } from './request-place-view';

/**
 * The one address for "Enrol" and "Request a place" (two ids: the class and the weekly time). The class decides: an online class
 * is confirmed and paid (`EnrolView`), a class at a home asks for a place with no payment step (`RequestPlaceView`). The class is the
 * one the screens already read (the same query), and a failed read is left to the online view, which shows "nothing here" or the
 * API's own sentence.
 */
export function EnrolEntry({ classId, sectionId }: { classId: string; sectionId: string }) {
  const { colors } = useAppTheme();
  const group = useGroupClass(classId);
  if (group.data && isHomeClass(group.data.deliveryMode)) return <RequestPlaceView classId={classId} sectionId={sectionId} />;
  if (!group.data && !group.isError) return group.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void group.refetch()} /> : <ActivityIndicator color={colors.primary} />;
  return <EnrolView classId={classId} sectionId={sectionId} />;
}
