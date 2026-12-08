import { useState } from 'react';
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
import { Button, Card, EmptyState, Text } from '../ui';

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
      <Text variant="heading">{t('mobile.reportcards.documents.heading')}</Text>
      {dataSaver ? <Text variant="caption">{t('mobile.reportcards.documents.dataNote')}</Text> : null}
      {list.length === 0 ? (
        <Card accessibilityRole="summary">
          <Text variant="label">{t('mobile.reportcards.documents.empty.title')}</Text>
          <Text>{t('mobile.reportcards.documents.empty.body')}</Text>
        </Card>
      ) : (
        list.map((document) => <DocumentCard key={document.id} document={document} />)
      )}

      <Text variant="heading">{t('mobile.reportcards.requests.heading')}</Text>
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
        <Text>{t('mobile.reportcards.requests.empty')}</Text>
      ) : (
        asked.map((item) => <RequestCard key={item.id} request={item} schoolId={schoolId} />)
      )}
      {sent ? (
        <Card accessibilityRole="alert" accessibilityLiveRegion="polite">
          <Text variant="label" tone="primary">
            {t('mobile.reportcards.request.sent')}
          </Text>
        </Card>
      ) : null}
      {hasOpenRequest(requests.data) ? (
        <Text variant="caption">{t('mobile.reportcards.requests.waiting')}</Text>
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
  const formatDate = useFormatCivilDate();
  const share = useSharePdf(t('mobile.reportcards.share.dialog'));
  const type = t(DOCUMENT_TYPE_LABEL[document.documentType]);
  const heading = documentHeading(document).join(' · ');
  const title = heading || type;
  const outcome = share.data;
  return (
    <Card>
      <Text variant="label" tone="primary">
        {[type, document.purpose ? t(PURPOSE_LABEL[document.purpose]) : null].filter(Boolean).join(' · ')}
      </Text>
      {heading ? <Text variant="heading">{heading}</Text> : null}
      {document.serialNo ? <Text variant="caption">{document.serialNo}</Text> : null}
      <Text variant="caption">{t('mobile.reportcards.documents.issued', { date: formatDate(document.issuedOn) })}</Text>
      {share.isError ? (
        <ProblemBanner error={share.error} fallbackTitle={t('mobile.reportcards.share.failedTitle')} fallbackBody={t('mobile.reportcards.share.failedBody')} />
      ) : null}
      {outcome === 'unavailable' ? (
        <Text accessibilityRole="alert" accessibilityLiveRegion="polite" tone="primary">
          {t('mobile.reportcards.share.unavailable')}
        </Text>
      ) : null}
      <Button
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
    <Card>
      <Text variant="label" tone="primary">
        {t(PURPOSE_LABEL[request.purpose])}
      </Text>
      <Text variant="heading">{t(REQUEST_STATUS_LABEL[request.status])}</Text>
      {request.declineReason ? <Text>{t(DECLINE_LABEL[request.declineReason])}</Text> : null}
      <Text variant="caption">{t('mobile.reportcards.requests.asked', { date: format(request.requestedAt) })}</Text>
      {request.decidedAt ? <Text variant="caption">{t('mobile.reportcards.requests.answered', { date: format(request.decidedAt) })}</Text> : null}
    </Card>
  );
}
