import { Suspense, lazy, type ComponentProps } from 'react';
import { ActivityIndicator, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import type { CodeDisplay as CodeDisplayType } from './code-display';
import type { ScannerCamera as ScannerCameraType } from './scanner-camera';

/**
 * The camera and the QR drawing are used on a few screens by few people, so their JavaScript (expo-camera, react-native-qrcode-svg)
 * is evaluated only when one of those screens is opened (M14c): `import()` instead of a top-level import. Metro still bundles the
 * modules, so the bundle does not shrink; the app's start does less work.
 */
const Scanner = lazy(() => import('./scanner-camera').then((module) => ({ default: module.ScannerCamera })));
const Display = lazy(() => import('./code-display').then((module) => ({ default: module.CodeDisplay })));

function Waiting() {
  const { colors } = useAppTheme();
  return (
    <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 }}>
      <ActivityIndicator color={colors.primary} />
    </View>
  );
}

export function ScannerCamera(props: ComponentProps<typeof ScannerCameraType>) {
  return (
    <Suspense fallback={<Waiting />}>
      <Scanner {...props} />
    </Suspense>
  );
}

export function CodeDisplay(props: ComponentProps<typeof CodeDisplayType>) {
  return (
    <Suspense fallback={<Waiting />}>
      <Display {...props} />
    </Suspense>
  );
}
