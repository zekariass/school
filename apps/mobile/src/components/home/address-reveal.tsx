import { useMutation } from '@tanstack/react-query';
import { useFocusEffect } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useEffect, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { addressReadOptions, dropsAddressIn, shownForMs, toShown, type ShownAddress } from '@/lib/home/address';
import { readFamilyAddress, readTutorAddress } from '@/lib/home/requests';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text } from '../ui';

import { InlineProblem } from './parts';

/**
 * "Show the address": the one place the home address is read, and only when the person presses the button. The read goes through
 * a mutation of `addressReadOptions` (`gcTime: 0`, never a query), the answer is copied into this component's own state and the
 * mutation is reset at once, so **nothing keeps it**: not the query cache, not the mutation cache, not storage, a route, a
 * notification or a log. It leaves the screen when the person hides it, after two minutes (or when its reading window closes
 * sooner), when the app leaves the foreground (the task switcher takes a picture of the screen), when the screen loses focus
 * (another screen is pushed over it) and when this component goes. The tutor also reads the requesting adult's given name here,
 * and nowhere else. `shown` (the starting state) is for tests only.
 */
export function AddressReveal({ requestId, role, shown: initial }: { requestId: string; role: 'family' | 'tutor'; shown?: ShownAddress }) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const [shown, setShown] = useState<ShownAddress | null>(initial ?? null);
  const read = useMutation(addressReadOptions(() => (role === 'tutor' ? readTutorAddress(requestId) : readFamilyAddress(requestId))));
  const hide = useCallback(() => setShown(null), []);

  useEffect(() => {
    if (!shown) return undefined;
    const timer = setTimeout(hide, shownForMs(shown.readableUntil, Date.now()));
    // Put away (the home button, another app, the screen locked) is as good as left: the address goes.
    const subscription = AppState.addEventListener('change', (state) => {
      if (dropsAddressIn(state)) hide();
    });
    return () => {
      clearTimeout(timer);
      subscription.remove();
    };
  }, [shown, hide]);

  // Another screen pushed over this one: the address is not left on a screen nobody is looking at.
  useFocusEffect(useCallback(() => hide, [hide]));

  const show = () => {
    read.mutate(undefined, {
      onSuccess: (answer) => {
        setShown(toShown(answer));
        // The mutation's own copy of the answer is dropped now: only this component's state holds it.
        read.reset();
      },
    });
  };

  return (
    <Card accessibilityLabel={t('mobile.home.address.title')}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        <SymbolView name={{ ios: 'mappin.circle.fill', android: 'location_on', web: 'location_on' } as SymbolViewProps['name']} size={22} tintColor={colors.primary} />
        <Text variant="heading">{t('mobile.home.address.title')}</Text>
      </View>
      {shown ? (
        <View accessibilityLiveRegion="polite" style={{ gap: spacing[2] }}>
          {shown.requesterName ? <Text>{t('mobile.home.address.requestedBy', { name: shown.requesterName })}</Text> : null}
          <View accessible accessibilityLabel={t('mobile.home.address.shownLabel')} style={{ padding: spacing[4], borderRadius: radii.xl, backgroundColor: colors.muted }}>
            <Text variant="label">{shown.address}</Text>
          </View>
          <Text variant="caption">{t('mobile.home.address.shownNote')}</Text>
          <Button variant="ghost" label={t('mobile.home.address.hide')} onPress={hide} />
        </View>
      ) : (
        <>
          <Text variant="caption">{t(role === 'tutor' ? 'mobile.home.address.hiddenTutor' : 'mobile.home.address.hiddenFamily')}</Text>
          <Button label={read.isPending ? t('mobile.home.address.showing') : t('mobile.home.address.show')} disabled={read.isPending} onPress={show} />
        </>
      )}
      {read.isError ? <InlineProblem error={read.error} fallback={t('mobile.home.address.failed')} /> : null}
    </Card>
  );
}
