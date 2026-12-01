import { useEffect } from 'react';
import { AccessibilityInfo, Platform } from 'react-native';

/**
 * Says `message` to a screen-reader user each time it changes to a new non-empty text (a form error, a failed request). Android
 * already reads a node with `accessibilityLiveRegion` when its text changes; iOS ignores live regions, so there the message is
 * announced explicitly. The text is only handed to the screen reader: it is never logged or stored.
 */
export function useAnnounce(message: string | null | undefined): void {
  useEffect(() => {
    if (Platform.OS === 'ios' && message) AccessibilityInfo.announceForAccessibility(message);
  }, [message]);
}
