import { useMutation } from '@tanstack/react-query';
import { useFocusEffect } from 'expo-router';
import { allowScreenCaptureAsync, preventScreenCaptureAsync } from 'expo-screen-capture';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { readFamilyVenue, readTutorVenue } from '@/lib/groups/requests';
import { VENUE_CAPTURE_KEY, dropsVenueIn, revealVenue, shownForMs, venueReadOptions, type ShownVenue } from '@/lib/groups/venue';
import { createCaptureLock } from '@/lib/payouts/capture';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { InlineProblem } from '../home/parts';
import { Button, Card, Text } from '../ui';

export type VenueTarget = { kind: 'family'; placeId: string } | { kind: 'tutor'; sectionId: string };

/**
 * "Show the place": the one place the venue of a class at a home is read, and only when the person presses the button, in this order:
 * screenshot and recording protection on (fail closed: if it cannot be turned on nothing is read), then the read through a one-shot
 * mutation (`venueReadOptions`: `gcTime: 0`, never a query), the answer copied into this component's own state and the mutation reset
 * at once, so **nothing keeps it**: not the query cache, not the mutation cache, not storage, a route, a notification or a log. It leaves
 * the screen when the person hides it, after two minutes (or when its reading window closes sooner), when the app leaves the foreground
 * (the task switcher takes a picture of the screen), when the screen loses focus and when this component goes; protection is given back
 * at the same moments. The text is not a live region (a screen reader reads it when it is focused), and an answer that arrives after the
 * person left is dropped, never shown. `shown` (the starting state) is for tests only.
 */
export function VenueReveal({ target, shown: initial }: { target: VenueTarget; shown?: ShownVenue }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const [shown, setShown] = useState<ShownVenue | null>(initial ?? null);
  const [busy, setBusy] = useState(false);
  const [unprotected, setUnprotected] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const read = useMutation(venueReadOptions(() => (target.kind === 'tutor' ? readTutorVenue(target.sectionId) : readFamilyVenue(target.placeId))));
  // Protection is turned on before the venue is asked for, and given back when it is hidden, left or the component goes.
  const lock = useMemo(() => createCaptureLock({ prevent: preventScreenCaptureAsync, allow: allowScreenCaptureAsync }, VENUE_CAPTURE_KEY), []);
  const focused = useRef(false);
  useEffect(() => {
    lock.revive();
    return () => void lock.dispose();
  }, [lock]);
  const hide = useCallback(() => {
    setShown(null);
    void lock.release();
  }, [lock]);

  useEffect(() => {
    if (!shown) return undefined;
    const timer = setTimeout(hide, shownForMs(shown.readableUntil, Date.now()));
    // Put away (the home button, another app, the screen locked) is as good as left: the venue goes.
    const subscription = AppState.addEventListener('change', (state) => {
      if (dropsVenueIn(state)) hide();
    });
    return () => {
      clearTimeout(timer);
      subscription.remove();
    };
  }, [shown, hide]);

  // Another screen pushed over this one: the venue is not left on a screen nobody is looking at.
  useFocusEffect(
    useCallback(() => {
      focused.current = true;
      return () => {
        focused.current = false;
        hide();
      };
    }, [hide]),
  );

  const show = async () => {
    if (busy) return;
    setBusy(true);
    setUnprotected(false);
    setFailure(null);
    const result = await revealVenue({
      lock,
      run: () => read.mutateAsync(),
      reset: read.reset,
      isCurrent: () => focused.current && AppState.currentState === 'active',
    });
    setBusy(false);
    if (result.kind === 'shown') setShown(result.shown);
    else if (result.kind === 'unprotected') setUnprotected(true);
    else if (result.kind === 'failed') setFailure({ error: result.error });
  };

  return (
    <Card accessibilityLabel={t('mobile.groups.home.venue.title')}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: 'mappin.circle.fill', android: 'location_on', web: 'location_on' } as SymbolViewProps['name']} size={22} tintColor={colors.brand} />
        </View>
        <Text variant="heading">{t('mobile.groups.home.venue.title')}</Text>
      </View>
      {shown ? (
        <View style={{ gap: spacing[2] }}>
          <View accessible accessibilityLabel={`${t('mobile.groups.home.venue.shownLabel')}: ${shown.venue}`} style={{ padding: spacing[4], borderRadius: radiusRoles.card, backgroundColor: colors.raised }}>
            <Text variant="label">{shown.venue}</Text>
          </View>
          <Text variant="caption">{t('mobile.groups.home.venue.shownNote')}</Text>
          <Button variant="secondary" label={t('mobile.groups.home.venue.hide')} onPress={hide} />
        </View>
      ) : (
        <>
          <Text variant="caption">{t(target.kind === 'tutor' ? 'mobile.groups.home.venue.hiddenTutor' : 'mobile.groups.home.venue.hiddenFamily')}</Text>
          <Button label={busy ? t('mobile.groups.home.venue.showing') : t('mobile.groups.home.venue.show')} disabled={busy} onPress={() => void show()} />
        </>
      )}
      {unprotected ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {t('mobile.groups.home.venue.unprotected')}
        </Text>
      ) : null}
      {failure ? <InlineProblem error={failure.error} fallback={t('mobile.groups.home.venue.failed')} /> : null}
    </Card>
  );
}
