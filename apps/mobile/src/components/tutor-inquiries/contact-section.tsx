import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { ReportSheet } from '../moderation/report-sheet';
import { Button } from '../ui';

/**
 * Under a tutor's public profile: "Report this profile", always one tap away (the API decides who may report which profile).
 * Messaging the tutor ("Message tutor", offered only where the API's capabilities allow it) is in the profile's bottom bar, so there
 * is one place and one name for it; the first-message form carries the statement of what the tutor will see.
 */
export function ContactSection({ tutorId }: { tutorId: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [reporting, setReporting] = useState(false);

  return (
    <View style={{ gap: spacing[3] }}>
      <Button variant="ghost" label={t('mobile.tutorInquiries.contact.report')} onPress={() => setReporting(true)} />
      <ReportSheet target={reporting ? { type: 'TUTOR_PROFILE', id: tutorId, schoolId: null } : null} onClose={() => setReporting(false)} />
    </View>
  );
}
