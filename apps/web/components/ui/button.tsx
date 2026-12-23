import * as React from "react"
import { cva, type VariantProps } from "class-variance-authority"
import { cn } from "@/lib/utils"
import { Slot } from "radix-ui"

/** Buttons of the new look: radius 6, a bold label that wraps (the button grows with it), no shadow, a 2 px focus ring. 48 px by default, 56 px (`lg`) for the main action of a form page, 40 px (`sm`) for table and filter actions. */
const buttonVariants = cva(
  "inline-flex shrink-0 items-center justify-center gap-2 rounded-md text-center text-button font-bold whitespace-normal transition-colors outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50 aria-invalid:border-destructive [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-5",
  {
    variants: {
      variant: {
        // Primary: solid brand colour, white text.
        default: "bg-primary text-primary-foreground hover:bg-primary-pressed",
        // Destructive: soft red with a red border.
        destructive:
          "border-[1.5px] border-destructive bg-danger-soft text-destructive hover:bg-pressed focus-visible:ring-destructive",
        // Secondary: the raised surface with a 1.5 px strong border (`outline` is the same look under its old name).
        outline:
          "border-[1.5px] border-border-strong bg-raised text-foreground hover:bg-pressed",
        secondary:
          "border-[1.5px] border-border-strong bg-raised text-foreground hover:bg-pressed",
        // Tertiary: text only, in the brand text colour.
        ghost: "text-brand hover:bg-raised",
        link: "text-brand underline-offset-4 hover:underline",
      },
      size: {
        default: "min-h-12 px-5 py-2.5 has-[>svg]:px-4",
        xs: "min-h-6 gap-1 rounded-sm px-2 text-xs has-[>svg]:px-1.5 [&_svg:not([class*='size-'])]:size-3",
        sm: "min-h-10 gap-1.5 px-3 py-2 text-[0.9375rem] leading-snug has-[>svg]:px-2.5 [&_svg:not([class*='size-'])]:size-4",
        lg: "min-h-14 px-7 py-3 has-[>svg]:px-5",
        icon: "size-12 p-0",
        "icon-xs": "size-6 rounded-sm p-0 [&_svg:not([class*='size-'])]:size-3",
        "icon-sm": "size-10 p-0 [&_svg:not([class*='size-'])]:size-4",
        "icon-lg": "size-14 p-0",
      },
    },
    defaultVariants: {
      variant: "default",
      size: "default",
    },
  }
)

function Button({
  className,
  variant = "default",
  size = "default",
  asChild = false,
  ...props
}: React.ComponentProps<"button"> &
  VariantProps<typeof buttonVariants> & {
    asChild?: boolean
  }) {
  const Comp = asChild ? Slot.Root : "button"

  return (
    <Comp
      data-slot="button"
      data-variant={variant}
      data-size={size}
      className={cn(buttonVariants({ variant, size, className }))}
      {...props}
    />
  )
}

export { Button, buttonVariants }
