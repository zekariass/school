import { Suspense, lazy, type ComponentProps } from 'react';
import { View } from 'react-native';
import type QRCodeType from 'react-native-qrcode-svg';

/** react-native-qrcode-svg is loaded when a code is first drawn, not when the app starts (M14c; see `attendance-qr/lazy.tsx`). */
const QRCode = lazy(() => import('react-native-qrcode-svg'));

export function LazyQRCode(props: ComponentProps<typeof QRCodeType>) {
  const size = typeof props.size === 'number' ? props.size : 100;
  return (
    <Suspense fallback={<View style={{ width: size, height: size }} />}>
      <QRCode {...props} />
    </Suspense>
  );
}
