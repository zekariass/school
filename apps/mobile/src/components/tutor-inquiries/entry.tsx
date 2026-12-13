import { useTranslations } from 'use-intl';

import { showsInquiryEntry } from '@/lib/tutor-inquiries/model';
import { useInquiryCapabilities } from '@/lib/tutor-inquiries/queries';

import { EntryCard } from '../grading/entry-card';

/**
 * "Tutor conversations" on a guardian's home screen: only when the API says this person may contact tutors, or is a tutor (who
 * can only reply). A person who has neither (a child account answers 404) sees nothing.
 */
export function TutorInquiriesEntry() {
  const t = useTranslations();
  const capabilities = useInquiryCapabilities();
  if (capabilities.isError || !showsInquiryEntry(capabilities.data)) return null;
  const tutor = capabilities.data?.isTutor === true;
  return (
    <EntryCard
      title={t('mobile.tutorInquiries.entry.title')}
      body={tutor ? t('mobile.tutorInquiries.entry.bodyTutor') : t('mobile.tutorInquiries.entry.body')}
      icon={{ ios: 'bubble.left.and.bubble.right.fill', android: 'forum' }}
      href="/tutor-inquiries"
      quiet
    />
  );
}
