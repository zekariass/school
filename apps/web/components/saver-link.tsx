"use client";

import type { ComponentProps } from "react";
import { useLinkPrefetch } from "@/components/data-saver";
import { BaseLink } from "@/i18n/navigation-base";

/**
 * next-intl's `Link` with `prefetch={false}` while the data saver is on (and until the preference is known after
 * hydration). A `prefetch` prop passed by the caller wins.
 */
export function SaverLink({ prefetch, ...props }: ComponentProps<typeof BaseLink>) {
  const automatic = useLinkPrefetch();
  return <BaseLink {...props} prefetch={prefetch ?? automatic} />;
}
