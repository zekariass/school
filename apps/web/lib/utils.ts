import { clsx, type ClassValue } from "clsx";
import { extendTailwindMerge } from "tailwind-merge";

/** The named text styles of the new look (`text-title1`, `text-callout`, ... from `@school/design-tokens`): sizes, not colours. */
export const TEXT_STYLE_NAMES = ["display", "title1", "title2", "heading", "numeral", "body", "callout", "label", "caption", "overline", "button"] as const;

const twMerge = extendTailwindMerge({
  extend: {
    classGroups: {
      // Without this `text-overline text-muted-foreground` would be read as two colours and the first one dropped.
      "font-size": [{ text: [...TEXT_STYLE_NAMES] }],
    },
  },
});

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}
