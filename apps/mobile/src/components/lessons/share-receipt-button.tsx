import { Share } from 'react-native';

import { Button } from '../ui';

/**
 * "Share receipt": the system share sheet with a plain-text receipt (`lib/tutoring/receipt-share.ts`: reference, date, amount, currency,
 * the tutor's display name; no child). React Native's own `Share`, so no native package; nothing is kept, copied or logged, and a
 * dismissed sheet is not an error.
 */
export function ShareReceiptButton({ text, label }: { text: string; label: string }) {
  return <Button variant="secondary" label={label} onPress={() => void Share.share({ message: text }).catch(() => undefined)} />;
}
