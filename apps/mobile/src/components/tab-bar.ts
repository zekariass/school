import { tabBarStyle } from '@/components/tab-bar-style';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** Shared NativeTabs styling props from the theme (see `tabBarStyle`). */
export function useTabBarProps() {
  const { colors, text } = useAppTheme();
  return tabBarStyle(colors, text('label').fontFamily);
}
