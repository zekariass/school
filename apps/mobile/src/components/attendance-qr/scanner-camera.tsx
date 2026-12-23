import { CameraView, useCameraPermissions } from 'expo-camera';
import { useIsFocused } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useEffect, useState } from 'react';
import { AppState, Linking, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Button, Card, Text } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

export interface ScannerCameraProps {
  /** Called for every frame that reads a QR code (the caller de-duplicates). */
  onRead: (data: string) => void;
  /** Accessible name of the camera area. */
  label: string;
  /** What the camera is for, shown before the person is asked for permission (the OS prompt has its own text). */
  explanation: string;
  /** The frame's colour while a result is shown (from the design tokens: success, warning...). */
  frameColor?: string | undefined;
  /** Paused while a result is being read (the camera sees the same code many times a second). */
  paused?: boolean;
  /** Extra line under the camera ("hold the card inside the frame"). */
  hint?: string;
}

/**
 * The camera of the QR scanners. Camera only: no microphone, no photos, no video, no location; the preview is never recorded
 * or stored (no capture API is used, only `onBarcodeScanned`). The permission is asked for only after the person has read why,
 * by tapping "Allow camera" on this screen: nothing is requested before the screen is opened. The camera runs only while the
 * screen is in front and the app is active. A phone without a usable camera gets the same words as a refusal.
 */
export function ScannerCamera({ onRead, label, explanation, frameColor, paused = false, hint }: ScannerCameraProps) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const focused = useIsFocused();
  const [permission, requestPermission] = useCameraPermissions();
  const [appActive, setAppActive] = useState(AppState.currentState === 'active');
  const [cameraError, setCameraError] = useState(false);
  const [torch, setTorch] = useState(false);

  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => setAppActive(state === 'active'));
    return () => subscription.remove();
  }, []);

  const showCamera = permission?.granted && focused && appActive && !cameraError;

  if (!showCamera) {
    return (
      <Card accessibilityLabel={label}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView
            name={cameraError || (permission && !permission.granted && !permission.canAskAgain) ? { ios: 'video.slash.fill', android: 'videocam_off', web: 'videocam_off' } : { ios: 'camera.fill', android: 'photo_camera', web: 'photo_camera' }}
            size={22}
            tintColor={colors.mutedForeground}
          />
        </View>
        {cameraError ? (
          <Text tone="muted">{t('mobile.attendanceQr.camera.unavailable')}</Text>
        ) : !permission ? (
          <Text tone="muted">{t('common.loading')}</Text>
        ) : permission.granted ? (
          <Text tone="muted">{t('mobile.attendanceQr.camera.paused')}</Text>
        ) : permission.canAskAgain ? (
          <>
            <Text variant="heading">{t('mobile.attendanceQr.camera.permissionTitle')}</Text>
            <Text variant="callout" tone="muted">
              {explanation}
            </Text>
            <Button label={t('mobile.attendanceQr.camera.allow')} onPress={() => void requestPermission()} />
          </>
        ) : (
          <>
            <Text tone="muted">{t('mobile.attendanceQr.camera.denied')}</Text>
            <Button variant="secondary" label={t('mobile.attendanceQr.camera.openSettings')} onPress={() => void Linking.openSettings()} />
          </>
        )}
      </Card>
    );
  }

  return (
    <View style={{ gap: spacing[2] }}>
      <View style={{ aspectRatio: 1, borderRadius: radiusRoles.card, overflow: 'hidden', backgroundColor: colors.muted }} accessibilityLabel={label}>
        <CameraView
          style={{ flex: 1 }}
          facing="back"
          enableTorch={torch}
          barcodeScannerSettings={{ barcodeTypes: ['qr'] }}
          {...(paused ? {} : { onBarcodeScanned: ({ data }: { data: string }) => onRead(data) })}
          onMountError={() => setCameraError(true)}
        />
        <View pointerEvents="none" style={{ position: 'absolute', top: '12%', left: '12%', right: '12%', bottom: '12%', borderRadius: radiusRoles.card, borderWidth: 4, borderColor: frameColor ?? '#FFFFFF' }} />
        <Pressable
          accessibilityRole="switch"
          accessibilityLabel={t('mobile.attendanceQr.camera.torch')}
          accessibilityState={{ checked: torch }}
          onPress={() => setTorch((on) => !on)}
          style={{ position: 'absolute', right: spacing[3], bottom: spacing[3], minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: spacing[4], borderRadius: radiusRoles.control, backgroundColor: colors.card }}>
          <Text variant="label">{t(torch ? 'mobile.attendanceQr.camera.torchOn' : 'mobile.attendanceQr.camera.torchOff')}</Text>
        </Pressable>
      </View>
      {hint ? (
        <Text variant="caption" style={{ textAlign: 'center' }}>
          {hint}
        </Text>
      ) : null}
    </View>
  );
}
