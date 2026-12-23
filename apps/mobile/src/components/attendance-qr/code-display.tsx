import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, AppState, View, useWindowDimensions } from 'react-native';
import QRCode from 'react-native-qrcode-svg';
import { useTranslations } from 'use-intl';

import { Button, Notice, Text } from '@/components/ui';
import { ApiRequestError, problemOf } from '@/lib/api-error';
import {
  REFRESH_RETRY_MS,
  clockIsOff,
  codeHealth,
  countdownOf,
  coverageLeftMs,
  currentWindow,
  mergeBank,
  needsRefresh,
  toBank,
  type CodeBank,
} from '@/lib/attendance-qr/codes';
import { registerAttendanceQrWiper } from '@/lib/attendance-qr/memory';
import { fetchCodes } from '@/lib/attendance-qr/requests';
import { wholeMinutes } from '@/lib/attendance-qr/time';
import { useAppTheme } from '@/lib/theme/theme-provider';

const KEEP_AWAKE_TAG = 'attendance-qr-display';
/** Retry sooner while nothing can be shown yet. */
const FIRST_RETRY_MS = 4_000;

export type DisplayStop = 'closed' | 'forbidden';

/**
 * The rotating code, full width. The codes of the current window and the next ten minutes are asked for once and then kept
 * **in this component's memory only**, so the display keeps rotating with no connection; they are never given to a query, a
 * key, storage or a log, and are dropped when the screen goes away, at sign-out (`registerAttendanceQrWiper`) or when the API
 * says the session is closed. The window shown comes from the server's clock (corrected by the offset of the last answer),
 * not the phone's. The screen is kept awake while the code is up. The QR is always black on white, whatever the theme:
 * scanners need the contrast.
 */
export function CodeDisplay({ schoolId, sessionId, onStopped }: { schoolId: string; sessionId: string; onStopped?: (reason: DisplayStop) => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const { width } = useWindowDimensions();
  const [bank, setBank] = useState<CodeBank | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const [stopped, setStopped] = useState<DisplayStop | null>(null);
  const [offline, setOffline] = useState(false);
  const loading = useRef(false);
  const lastAttempt = useRef(0);
  const alive = useRef(true);
  const onStoppedRef = useRef(onStopped);
  useEffect(() => {
    onStoppedRef.current = onStopped;
  }, [onStopped]);

  useEffect(() => {
    alive.current = true;
    const unregister = registerAttendanceQrWiper(() => setBank(null));
    return () => {
      alive.current = false;
      unregister();
    };
  }, []);

  useEffect(() => {
    activateKeepAwakeAsync(KEEP_AWAKE_TAG).catch(() => undefined);
    return () => {
      deactivateKeepAwake(KEEP_AWAKE_TAG).catch(() => undefined);
    };
  }, []);

  const load = useCallback(async () => {
    if (loading.current) return;
    loading.current = true;
    lastAttempt.current = Date.now();
    try {
      const answer = await fetchCodes(schoolId, sessionId);
      const fresh = toBank(answer, Date.now());
      if (alive.current && fresh) {
        setBank((old) => mergeBank(old, fresh, Date.now()));
        setOffline(false);
      }
    } catch (error) {
      if (!alive.current) return;
      const status = error instanceof ApiRequestError ? error.status : undefined;
      if (problemOf(error)?.code === 'attendance.qr_session_closed') {
        setStopped('closed');
        setBank(null);
        onStoppedRef.current?.('closed');
      } else if (status === 403 || status === 404) {
        setStopped('forbidden');
        setBank(null);
        onStoppedRef.current?.('forbidden');
      } else {
        // No connection, or the server is busy: what is in memory keeps showing until it runs out.
        setOffline(true);
      }
    } finally {
      loading.current = false;
    }
  }, [schoolId, sessionId]);

  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        lastAttempt.current = 0;
        setNow(Date.now());
      }
    });
    return () => {
      clearInterval(timer);
      subscription.remove();
    };
  }, []);

  useEffect(() => {
    if (stopped || !needsRefresh(bank, now)) return;
    if (now - lastAttempt.current < (bank ? REFRESH_RETRY_MS : FIRST_RETRY_MS)) return;
    void load();
  }, [bank, now, stopped, load]);

  const window = bank ? currentWindow(bank, now) : null;
  const health = codeHealth(bank, now);
  const qrSize = Math.min(width - spacing[5] * 2 - 48, 340);
  const countdown = window && bank ? countdownOf(window, bank, now) : null;

  if (stopped) {
    return (
      <Notice tone="danger" accessibilityRole="alert" title={t(stopped === 'closed' ? 'mobile.attendanceQr.display.closedTitle' : 'mobile.attendanceQr.display.forbiddenTitle')}>
        {t(stopped === 'closed' ? 'mobile.attendanceQr.display.closedBody' : 'mobile.attendanceQr.display.forbiddenBody')}
      </Notice>
    );
  }

  return (
    <View style={{ alignItems: 'center', gap: spacing[3] }}>
      {window && bank ? (
        <View
          accessible
          accessibilityRole="image"
          accessibilityLabel={t('mobile.attendanceQr.display.qrLabel')}
          style={{ backgroundColor: '#FFFFFF', padding: 20, borderRadius: radiusRoles.card }}>
          <QRCode value={window.payload} size={qrSize} color="#000000" backgroundColor="#FFFFFF" ecl="M" quietZone={0} />
        </View>
      ) : (
        <View style={{ height: qrSize + 40, width: qrSize + 40, alignItems: 'center', justifyContent: 'center', gap: spacing[3], borderRadius: radiusRoles.card, backgroundColor: colors.muted }}>
          {offline ? (
            <>
              <Text variant="heading" style={{ textAlign: 'center' }}>
                {t(bank ? 'mobile.attendanceQr.display.endedTitle' : 'mobile.attendanceQr.display.noCodesTitle')}
              </Text>
              <Text style={{ textAlign: 'center', paddingHorizontal: spacing[4] }}>
                {t(bank ? 'mobile.attendanceQr.display.endedBody' : 'mobile.attendanceQr.display.noCodesBody')}
              </Text>
              <Button
                variant="secondary"
                size="medium"
                fullWidth={false}
                label={t('common.retry')}
                onPress={() => {
                  lastAttempt.current = 0;
                  setNow(Date.now());
                }}
              />
            </>
          ) : (
            <ActivityIndicator color={colors.primary} />
          )}
        </View>
      )}

      {countdown && bank ? (
        <View style={{ alignSelf: 'stretch', gap: spacing[1] }}>
          <Text variant="label" style={{ textAlign: 'center' }} accessibilityLabel={t('mobile.attendanceQr.display.countdownLabel', { seconds: countdown.seconds })}>
            {t('mobile.attendanceQr.display.countdown', { seconds: countdown.seconds })}
          </Text>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ height: 8, borderRadius: 4, backgroundColor: colors.raised, overflow: 'hidden' }}>
            <View style={{ height: 8, width: `${Math.round(countdown.fraction * 100)}%`, backgroundColor: colors.primary }} />
          </View>
        </View>
      ) : null}

      {health === 'running-low' && bank ? (
        <Notice tone="warning" accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ alignSelf: 'stretch' }}>
          {t(offline ? 'mobile.attendanceQr.display.runningLowOffline' : 'mobile.attendanceQr.display.runningLow', { minutes: wholeMinutes(coverageLeftMs(bank, now)) })}
        </Notice>
      ) : null}
      {offline && health === 'ok' ? <Notice tone="info" accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ alignSelf: 'stretch' }}>
          {t('mobile.attendanceQr.display.offline')}
        </Notice> : null}
      {bank && clockIsOff(bank) ? <Notice tone="info" accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ alignSelf: 'stretch' }}>
          {t('mobile.attendanceQr.display.clockOff')}
        </Notice> : null}

      <Text variant="caption" style={{ textAlign: 'center' }}>
        {t('mobile.attendanceQr.display.brightness')}
      </Text>
    </View>
  );
}
