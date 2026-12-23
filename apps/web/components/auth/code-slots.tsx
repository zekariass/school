"use client";

import { Fragment, useState } from "react";
import { cn } from "@/lib/utils";

/**
 * A code field drawn as boxes: one box per character, in groups (a class code is 5 + 5, a sign-in code 6). It is still ONE
 * text input, laid transparently over the boxes, so typing, pasting, autofill (`one-time-code`), the keyboard and screen
 * readers behave exactly as with a plain field; the boxes are decoration and hidden from assistive technology. The value
 * is shown only here and in the input: never in a URL, storage or a log.
 */
export function CodeSlots({
  value,
  groups,
  invalid = false,
  disabled = false,
  className,
  ...input
}: Omit<React.ComponentProps<"input">, "value" | "className"> & {
  value: string;
  /** The boxes in each group, e.g. `[6]` or `[5, 5]`. */
  groups: readonly number[];
  invalid?: boolean;
  className?: string;
}) {
  const [focused, setFocused] = useState(false);
  const chars = Array.from(value.replace(/[^A-Za-z0-9]/g, "").toUpperCase());
  const total = groups.reduce((sum, size) => sum + size, 0);
  const activeIndex = Math.min(chars.length, total - 1);
  const starts = groups.map((_, groupIndex) => groups.slice(0, groupIndex).reduce((sum, size) => sum + size, 0));
  return (
    <div className={cn("relative", className)} data-slot="code-slots">
      <div aria-hidden className="flex items-center gap-2">
        {groups.map((size, groupIndex) => (
          <Fragment key={groupIndex}>
            {groupIndex > 0 ? <span className="text-xl font-bold text-muted-foreground">–</span> : null}
            <div className="flex min-w-0 flex-1 gap-1 sm:gap-1.5">
              {Array.from({ length: size }, (_, offset) => {
                const i = (starts[groupIndex] ?? 0) + offset;
                const char = chars[i];
                const active = focused && !disabled && i === activeIndex;
                return (
                  <span
                    key={i}
                    data-filled={char ? "true" : undefined}
                    className={cn(
                      "grid h-12 min-w-0 flex-1 place-items-center rounded-md border-[1.5px] border-input bg-raised font-mono text-xl font-extrabold transition-colors sm:h-14 sm:text-2xl",
                      char && "border-primary bg-primary-soft",
                      invalid && "border-2 border-destructive",
                      active && "border-2 border-ring",
                      disabled && "opacity-60",
                    )}
                  >
                    {char ?? ""}
                  </span>
                );
              })}
            </div>
          </Fragment>
        ))}
      </div>
      <input
        {...input}
        value={value}
        disabled={disabled}
        aria-invalid={invalid ? true : input["aria-invalid"]}
        onFocus={(event) => {
          setFocused(true);
          input.onFocus?.(event);
        }}
        onBlur={(event) => {
          setFocused(false);
          input.onBlur?.(event);
        }}
        className="absolute inset-0 size-full cursor-text rounded-md bg-transparent text-transparent caret-transparent opacity-0 outline-none"
      />
    </div>
  );
}
