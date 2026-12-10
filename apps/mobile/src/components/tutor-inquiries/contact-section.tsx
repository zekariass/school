import { router } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { mayStart } from '@/lib/tutor-inquiries/model';
import { useInquiryCapabilities } from '@/lib/tutor-inquiries/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ReportSheet } from '../moderation/report-sheet';
import { Button, Card, Text } from '../ui';

/**
 * Under a tutor's public profile: "Contact this tutor" and "Report this profile". Contact is offered only when the API's
 * capabilities say this person may contact tutors (and sent the notice to show first), and not when the listing itself says the tutor
 * is not taking new learners; the API checks every inquiry again and its refusal is shown in its own words. Report is always one tap
 * away: the API decides who may report which profile.
 */
export function ContactSection({ tutorId, acceptingLearners }: { tutorId: string; acceptingLearners: boolean | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const capabilities = useInquiryCapabilities();
  const [reporting, setReporting] = useState(false);
  const may = mayStart(capabilities.data);
  const paused = acceptingLearners === false;

  return (
    <View style={{ gap: spacing[3] }}>
      {may ? (
        <Card>
          <Text variant="heading" accessibilityRole="header">
            {t('mobile.tutorInquiries.contact.title')}
          </Text>
          <Text tone="muted">{paused ? t('mobile.tutorInquiries.contact.paused') : t('mobile.tutorInquiries.contact.body')}</Text>
          {paused ? null : (
            <Button
              label={t('mobile.tutorInquiries.contact.button')}
              onPress={() => router.push({ pathname: '/tutor-inquiries/new/[tutorId]', params: { tutorId } })}
            />
          )}
        </Card>
      ) : null}
      <Button variant="ghost" label={t('mobile.tutorInquiries.contact.report')} onPress={() => setReporting(true)} />
      <ReportSheet target={reporting ? { type: 'TUTOR_PROFILE', id: tutorId, schoolId: null } : null} onClose={() => setReporting(false)} />
    </View>
  );
}
