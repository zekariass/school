import { cn } from "@/lib/utils";

/**
 * A ring that empties as the code's window runs out, with the seconds left in the middle. It scales with its box (set the
 * size with CSS), uses the design tokens and does not animate for people who prefer reduced motion. Decorative: the
 * words around it say how often the code changes, so a screen reader is not interrupted every second.
 */
export function ProgressRing({ fraction, children, className }: { fraction: number; children?: React.ReactNode; className?: string }) {
  const radius = 44;
  const circumference = 2 * Math.PI * radius;
  const clamped = Math.min(1, Math.max(0, fraction));
  return (
    <div className={cn("relative aspect-square", className)} aria-hidden data-testid="progress-ring" data-fraction={clamped.toFixed(2)}>
      <svg viewBox="0 0 100 100" className="size-full -rotate-90">
        <circle cx="50" cy="50" r={radius} fill="none" strokeWidth="8" className="stroke-muted" />
        <circle
          cx="50"
          cy="50"
          r={radius}
          fill="none"
          strokeWidth="8"
          strokeLinecap="round"
          strokeDasharray={circumference}
          strokeDashoffset={circumference * (1 - clamped)}
          className="stroke-primary transition-[stroke-dashoffset] duration-300 ease-linear motion-reduce:transition-none"
        />
      </svg>
      <div className="absolute inset-0 grid place-items-center text-center font-bold tabular-nums">{children}</div>
    </div>
  );
}
