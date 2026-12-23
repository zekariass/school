import { Children, isValidElement, type ReactNode } from 'react';
import { View } from 'react-native';

import { useLargeText } from './use-large-text';

/**
 * Two or three buttons side by side in equal parts; at large text sizes (`useLargeText`) they stack, full width, so a label never
 * breaks inside a word. Empty children (`null`, `false`) are skipped.
 */
export function ButtonRow({ children, gap = 8 }: { children: ReactNode; gap?: number }) {
  const large = useLargeText();
  const items = Children.toArray(children).filter(isValidElement);
  return (
    <View style={{ flexDirection: large ? 'column' : 'row', gap }}>
      {items.map((child, i) => (
        <View key={child.key ?? i} style={large ? undefined : { flex: 1 }}>
          {child}
        </View>
      ))}
    </View>
  );
}
