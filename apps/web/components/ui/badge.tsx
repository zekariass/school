import * as React from "react"
import { cva, type VariantProps } from "class-variance-authority"
import { cn } from "@/lib/utils"
import { Slot } from "radix-ui"

/** A tag or status pill: radius 4, a soft tone fill with its text tone; the status tones carry a dot in the tone's solid colour. */
const DOT = "before:size-2 before:shrink-0 before:rounded-full before:content-['']"

const badgeVariants = cva(
  "inline-flex w-fit shrink-0 items-center justify-center gap-1.5 overflow-hidden rounded-full border border-transparent px-2 py-0.5 text-caption font-semibold whitespace-nowrap transition-colors focus-visible:ring-2 focus-visible:ring-ring aria-invalid:border-destructive [&>svg]:pointer-events-none [&>svg]:size-3",
  {
    variants: {
      variant: {
        default: "bg-primary-soft text-brand [a&]:hover:bg-pressed",
        secondary: "bg-raised text-foreground [a&]:hover:bg-pressed",
        destructive: `bg-danger-soft text-destructive before:bg-danger-fill ${DOT} [a&]:hover:bg-pressed`,
        success: `bg-success-soft text-success before:bg-success-fill ${DOT} [a&]:hover:bg-pressed`,
        warning: `bg-warning-soft text-warning before:bg-warning-fill ${DOT} [a&]:hover:bg-pressed`,
        info: `bg-info-soft text-info before:bg-info-fill ${DOT} [a&]:hover:bg-pressed`,
        outline: "border-border-strong text-foreground [a&]:hover:bg-raised",
        ghost: "[a&]:hover:bg-raised",
        link: "text-brand underline-offset-4 [a&]:hover:underline",
      },
    },
    defaultVariants: {
      variant: "default",
    },
  }
)

function Badge({
  className,
  variant = "default",
  asChild = false,
  ...props
}: React.ComponentProps<"span"> &
  VariantProps<typeof badgeVariants> & { asChild?: boolean }) {
  const Comp = asChild ? Slot.Root : "span"

  return (
    <Comp
      data-slot="badge"
      data-variant={variant}
      className={cn(badgeVariants({ variant }), className)}
      {...props}
    />
  )
}

export { Badge, badgeVariants }
