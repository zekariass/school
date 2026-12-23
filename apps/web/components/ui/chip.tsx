import { CheckIcon } from "lucide-react"

/**
 * The mark of a selected chip (a filter, a choice, a toggle): a check before the label, as in the design. It is decoration only
 * (`aria-hidden`); the chip's own `aria-pressed` / `aria-checked` still carries the state for assistive technology. Put it first
 * inside a chip that is `inline-flex items-center gap-2`.
 */
function ChipCheck({ selected }: { selected: boolean }) {
  return selected ? <CheckIcon aria-hidden data-slot="chip-check" className="size-4 shrink-0" /> : null
}

export { ChipCheck }
