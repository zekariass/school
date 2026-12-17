import { describe, expect, it } from "vitest";
import { trendGeometry } from "./trend";

const base = { width: 100, height: 50, pad: 5 };

describe("trendGeometry", () => {
  it("places weeks evenly and a ratio on a fixed 0 to 1 scale", () => {
    const g = trendGeometry({ ...base, ratio: true, values: [0, 0.5, 1] });
    expect(g.dots).toEqual([
      { x: 5, y: 45, index: 0 },
      { x: 50, y: 25, index: 1 },
      { x: 95, y: 5, index: 2 },
    ]);
    expect(g.path).toBe("M 5 45 L 50 25 L 95 5");
  });

  it("breaks the line at a week without a value instead of drawing a zero", () => {
    const g = trendGeometry({ ...base, ratio: true, values: [0.5, null, 0.5, 0.5] });
    expect(g.path.match(/M/g)).toHaveLength(1); // the lone first point is a dot only
    expect(g.dots.map((d) => d.index)).toEqual([0, 2, 3]);
    expect(g.path).toBe("M 65 25 L 95 25");
  });

  it("draws a single point as a dot with no path, centred", () => {
    const g = trendGeometry({ ...base, ratio: true, values: [0.4] });
    expect(g.path).toBe("");
    expect(g.dots).toEqual([{ x: 50, y: 29, index: 0 }]);
  });

  it("has nothing to draw without a value", () => {
    const g = trendGeometry({ ...base, ratio: false, values: [null, null], target: 100 });
    expect(g.dots).toEqual([]);
    expect(g.path).toBe("");
  });

  it("scales a non-ratio series to cover its target and puts the target line inside", () => {
    const g = trendGeometry({ ...base, ratio: false, values: [30, 60], target: 120 });
    expect(g.targetY).toBeDefined();
    // The target is above every value, so its line is above every dot.
    expect(g.targetY!).toBeLessThan(Math.min(...g.dots.map((d) => d.y)));
    expect(g.targetY!).toBeGreaterThanOrEqual(5);
  });

  it("omits the target line when it lies outside a ratio's scale", () => {
    expect(trendGeometry({ ...base, ratio: true, values: [0.5], target: 2 }).targetY).toBeUndefined();
    expect(trendGeometry({ ...base, ratio: true, values: [0.5], target: 0.5 }).targetY).toBe(25);
  });
});
