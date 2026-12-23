import { useWindowDimensions } from 'react-native';

import { isLargeText } from '@/lib/a11y/font-scale';

/** True while the system text size asks for stacked layouts (see `isLargeText`); follows changes of the setting. */
export function useLargeText(): boolean {
  return isLargeText(useWindowDimensions().fontScale);
}
