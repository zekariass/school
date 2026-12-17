/**
 * Geometry of a small trend line: pure, so it is tested without a DOM. Points are placed by week index; a week without a
 * value breaks the line (a gap is a gap, never a zero).
 */
export interface TrendInput {
  /** One entry per week, oldest first; null for a week without a value. */
  values: ReadonlyArray<number | null>;
  /** The target drawn as a dashed line (same unit as the values). */
  target?: number;
  /** A ratio runs from 0 to 1 whatever the data; other series from 0 to a little above their largest value. */
  ratio: boolean;
  width: number;
  height: number;
  /** Space kept free on every side so dots are not cut off. */
  pad: number;
}

export interface TrendGeometry {
  /** SVG path data: one "M x y L x y ..." run per stretch of consecutive weeks with a value; empty with fewer than two such weeks. */
  path: string;
  dots: Array<{ x: number; y: number; index: number }>;
  /** Vertical position of the target line; absent when there is no target or it lies outside the drawn range. */
  targetY?: number;
}

const round = (n: number) => Math.round(n * 100) / 100;

export function trendGeometry({ values, target, ratio, width, height, pad }: TrendInput): TrendGeometry {
  const present = values.filter((v): v is number => v !== null && Number.isFinite(v));
  const top = ratio ? Math.max(1, ...present) : Math.max(...present, target ?? 0, 1) * 1.1;
  const innerW = Math.max(0, width - 2 * pad);
  const innerH = Math.max(0, height - 2 * pad);
  const x = (i: number) => (values.length <= 1 ? width / 2 : pad + (innerW * i) / (values.length - 1));
  const y = (v: number) => pad + innerH * (1 - Math.min(Math.max(v, 0), top) / top);

  const dots: TrendGeometry["dots"] = [];
  const runs: string[] = [];
  let run: string[] = [];
  const flush = () => {
    if (run.length > 1) runs.push(run.join(" "));
    run = [];
  };
  values.forEach((v, index) => {
    if (v === null || !Number.isFinite(v)) {
      flush();
      return;
    }
    const px = round(x(index));
    const py = round(y(v));
    dots.push({ x: px, y: py, index });
    run.push(`${run.length === 0 ? "M" : "L"} ${px} ${py}`);
  });
  flush();

  const targetY = target !== undefined && target >= 0 && target <= top ? round(y(target)) : undefined;
  return { path: runs.join(" "), dots, targetY };
}
