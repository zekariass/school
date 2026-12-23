import { cva, type VariantProps } from "class-variance-authority"
import { CircleCheckIcon, InfoIcon, OctagonAlertIcon, TriangleAlertIcon, type LucideIcon } from "lucide-react"
import * as React from "react"
import { cn } from "@/lib/utils"

const noticeVariants = cva("flex gap-3 overflow-hidden rounded-sm border-s-4 p-3 sm:p-4", {
  variants: {
    tone: {
      neutral: "border-neutral-fill bg-raised",
      info: "border-info-fill bg-info-soft",
      success: "border-success-fill bg-success-soft",
      warning: "border-warning-fill bg-warning-soft",
      danger: "border-danger-fill bg-danger-soft",
    },
  },
  defaultVariants: { tone: "info" },
})

const ICONS: Record<NonNullable<VariantProps<typeof noticeVariants>["tone"]>, LucideIcon> = {
  neutral: InfoIcon,
  info: InfoIcon,
  success: CircleCheckIcon,
  warning: TriangleAlertIcon,
  danger: OctagonAlertIcon,
}

const INK = {
  neutral: "text-foreground",
  info: "text-info",
  success: "text-success",
  warning: "text-warning",
  danger: "text-destructive",
} as const

/**
 * A notice: the tone's soft fill, a 4 px bar of the tone's solid colour on the start side, radius 4, the tone's icon, an optional
 * title, the sentence and an optional action. The tone is never carried by colour alone (the icon differs and the words say what
 * happened). Give it `role="alert"` for something that appears after an action, `role="status"` for a calm hint.
 */
function Notice({
  tone = "info",
  title,
  icon,
  action,
  className,
  children,
  ...props
}: Omit<React.ComponentProps<"div">, "title"> &
  VariantProps<typeof noticeVariants> & {
    title?: React.ReactNode
    /** Replaces the tone's icon. */
    icon?: LucideIcon
    /** One thing to do next (a button or a link). */
    action?: React.ReactNode
  }) {
  const key = tone ?? "info"
  const Icon = icon ?? ICONS[key]
  return (
    <div data-slot="notice" data-tone={key} className={cn(noticeVariants({ tone }), className)} {...props}>
      <Icon aria-hidden className={cn("mt-0.5 size-5 shrink-0", INK[key])} />
      <div className="flex min-w-0 flex-1 flex-col gap-1.5">
        {title ? <p className={cn("font-semibold", INK[key])}>{title}</p> : null}
        <div className="text-callout text-foreground">{children}</div>
        {action ? <div className="pt-1">{action}</div> : null}
      </div>
    </div>
  )
}

export { Notice, noticeVariants }
