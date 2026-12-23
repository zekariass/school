import { useState } from 'react';
import { SymbolView } from 'expo-symbols';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate, useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useDataSaver } from '@/lib/data-saver/use-data-saver';
import { DECLINE_LABEL, DOCUMENT_TYPE_LABEL, PURPOSE_LABEL, REQUEST_STATUS_LABEL, documentHeading, hasOpenRequest } from '@/lib/reportcards/model';
import { useDocuments, useRequests, useSharePdf } from '@/lib/reportcards/queries';
import { viewState } from '@/lib/reportcards/state';
import type { MyDocument, TranscriptRequest } from '@/lib/reportcards/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, EmptyState, Notice, SectionLabel, Tag, Text } from '../ui';

import { NeedsConnection } from './needs-connection';
import { RequestSheet } from './request-sheet';

const ICON = { ios: 'doc.text', android: 'description' } as const;

/**
 * The issued report cards and transcripts of one child in one school (a student: their own), and the family's transcript
 * requests. Everything is shown exactly as the API sent it, in its order: nothing is filtered, summed or ranked here, and a mark,
 * an average or a rank is never shown on the phone (it is inside the PDF the school issued). A PDF is fetched only when the
 * person taps its button. `studentId` is the child for a guardian and absent for a student reading their own.
 */
export function DocumentsView({ schoolId, studentId }: { schoolId: string; studentId: string | undefined }) {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const dataSaver = useDataSaver();
  const documents = useDocuments(schoolId, studentId);
  const requests = useRequests(schoolId, studentId);
  const [asking, setAsking] = useState(false);
  const [sent, setSent] = useState(false);

  const list = documents.data ?? [];
  const state = viewState(documents, list.length > 0);

  if (state === 'off') return <EmptyState icon={ICON} title={t('mobile.reportcards.off.title')} body={t('mobile.reportcards.off.body')} />;
  if (state === 'gone') return <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.reportcards.gone.title')} body={t('mobile.reportcards.gone.body')} />;
  if (state === 'offline') return <NeedsConnection onRetry={() => void documents.refetch()} />;
  if (state === 'loading') return <ActivityIndicator color={colors.primary} />;
  if (state === 'error') {
    return (
      <ProblemBanner
        error={documents.error}
        fallbackTitle={t('mobile.reportcards.loadFailed')}
        fallbackBody={t('mobile.reportcards.tryAgain')}
        onRetry={() => void documents.refetch()}
      />
    );
  }

  const asked = requests.data ?? [];
  return (
    <View style={{ gap: spacing[4] }}>
      <SectionLabel label={t('mobile.reportcards.documents.heading')} />
      {dataSaver ? <Text variant="caption">{t('mobile.reportcards.documents.dataNote')}</Text> : null}
      {list.length === 0 ? (
        <Notice tone="neutral" accessibilityRole="summary" title={t('mobile.reportcards.documents.empty.title')}>
          {t('mobile.reportcards.documents.empty.body')}
        </Notice>
      ) : (
        list.map((document) => <DocumentCard key={document.id} document={document} />)
      )}

      <SectionLabel label={t('mobile.reportcards.requests.heading')} />
      {requests.isError ? (
        <ProblemBanner
          error={requests.error}
          fallbackTitle={t('mobile.reportcards.loadFailed')}
          fallbackBody={t('mobile.reportcards.tryAgain')}
          onRetry={() => void requests.refetch()}
        />
      ) : requests.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : asked.length === 0 ? (
        <Text variant="callout" tone="muted">{t('mobile.reportcards.requests.empty')}</Text>
      ) : (
        asked.map((item) => <RequestCard key={item.id} request={item} schoolId={schoolId} />)
      )}
      {sent ? (
        <Notice tone="success" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {t('mobile.reportcards.request.sent')}
        </Notice>
      ) : null}
      {hasOpenRequest(requests.data) ? (
        <Text variant="callout" tone="muted">{t('mobile.reportcards.requests.waiting')}</Text>
      ) : (
        <Button
          variant="secondary"
          label={t('mobile.reportcards.requests.button')}
          onPress={() => {
            setSent(false);
            setAsking(true);
          }}
        />
      )}
      {asking ? <RequestSheet schoolId={schoolId} studentId={studentId} onClose={() => setAsking(false)} onSent={() => setSent(true)} /> : null}
    </View>
  );
}

/** One issued document: what it is, when it was issued, and the button that hands its PDF to the system. */
function DocumentCard({ document }: { document: MyDocument }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const formatDate = useFormatCivilDate();
  const share = useSharePdf(t('mobile.reportcards.share.dialog'));
  const type = t(DOCUMENT_TYPE_LABEL[document.documentType]);
  const heading = documentHeading(document).join(' · ');
  const title = heading || type;
  const outcome = share.data;
  return (
    <Card>
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 40, height: 40, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft }}>
          <SymbolView name={ICON} size={22} tintColor={colors.brand} />
        </View>
        <View style={{ flex: 1, gap: 2 }}>
          <Text variant="caption" tone="primary">
            {[type, document.purpose ? t(PURPOSE_LABEL[document.purpose]) : null].filter(Boolean).join(' · ')}
          </Text>
          {heading ? <Text variant="heading">{heading}</Text> : null}
          {document.serialNo ? <Text variant="callout" tone="muted">{document.serialNo}</Text> : null}
          <Text variant="callout" tone="muted">{t('mobile.reportcards.documents.issued', { date: formatDate(document.issuedOn) })}</Text>
        </View>
      </View>
      {share.isError ? (
        <ProblemBanner error={share.error} fallbackTitle={t('mobile.reportcards.share.failedTitle')} fallbackBody={t('mobile.reportcards.share.failedBody')} />
      ) : null}
      {outcome === 'unavailable' ? (
        <Notice tone="warning" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {t('mobile.reportcards.share.unavailable')}
        </Notice>
      ) : null}
      <Button
        variant="secondary"
        label={share.isPending ? t('mobile.reportcards.documents.opening') : t('mobile.reportcards.documents.open')}
        accessibilityLabel={t('mobile.reportcards.documents.openFor', { title })}
        loading={share.isPending}
        onPress={() => share.mutate({ mediaId: document.mediaId, serialNo: document.serialNo })}
      />
    </Card>
  );
}

/** One transcript request: its purpose, the school's answer as the API sent it and the dates. */
function RequestCard({ request, schoolId }: { request: TranscriptRequest; schoolId: string }) {
  const t = useTranslations();
  const format = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  return (
    <Card style={{ gap: 8 }}>
      <Text variant="heading">{t(PURPOSE_LABEL[request.purpose])}</Text>
      <View style={{ alignSelf: 'flex-start' }}>
        <Tag tone={request.status === 'FULFILLED' ? 'success' : request.status === 'DECLINED' ? 'danger' : 'warning'} label={t(REQUEST_STATUS_LABEL[request.status])} />
      </View>
      {request.declineReason ? <Text variant="callout">{t(DECLINE_LABEL[request.declineReason])}</Text> : null}
      <Text variant="callout" tone="muted">{t('mobile.reportcards.requests.asked', { date: format(request.requestedAt) })}</Text>
      {request.decidedAt ? <Text variant="callout" tone="muted">{t('mobile.reportcards.requests.answered', { date: format(request.decidedAt) })}</Text> : null}
    </Card>
  );
}
