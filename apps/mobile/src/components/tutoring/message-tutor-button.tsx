import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { mayStart } from '@/lib/tutor-inquiries/model';
import { useInquiryCapabilities } from '@/lib/tutor-inquiries/queries';

import { Button } from '../ui';

/**
 * "Message tutor": opens the existing first-message form of the tutor inquiries (`/tutor-inquiries/new/{tutorId}`, the id only in the
 * route). Offered only when the API's inquiry capabilities say this person may contact tutors, and not when the listing says the tutor
 * is not taking new learners; the API checks every inquiry again and its refusal is shown there in its own words.
 */
export function MessageTutorButton({ tutorId, accepting, variant = 'ghost', fullWidth = true }: { tutorId: string | undefined; accepting: boolean | undefined; variant?: 'ghost' | 'secondary'; fullWidth?: boolean }) {
  const t = useTranslations();
  const capabilities = useInquiryCapabilities();
  if (!tutorId || capabilities.isError || !mayStart(capabilities.data) || accepting === false) return null;
  return <Button variant={variant} fullWidth={fullWidth} label={t('mobile.tutoring.message')} onPress={() => router.push({ pathname: '/tutor-inquiries/new/[tutorId]', params: { tutorId } })} />;
}
