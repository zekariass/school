import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';

import { describe, expect, it } from 'vitest';

import { SCREEN_INSET } from './layout';

const SRC = join(__dirname, '..', '..');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.tsx$/.test(name) && !/\.test\./.test(name) ? [path] : [];
  });
}

/** Inside a panel or sheet, not at a screen edge: these keep the spacing scale. */
const INNER = new Set(['components/ui/sheet.tsx', 'components/toolkit/timer-panel.tsx']);

describe('the side space of a screen', () => {
  it('is 12 points, 40% less than the 20 it used to be', () => {
    expect(SCREEN_INSET).toBe(20 * 0.6);
  });

  it('is never written as the old 20 points at a screen edge', () => {
    const offenders = sources(SRC)
      .map((file) => ({ file: relative(SRC, file), code: readFileSync(file, 'utf8') }))
      .filter(({ file, code }) => !INNER.has(file) && /(paddingHorizontal|marginHorizontal): -?spacing\[5\]/.test(code))
      .map(({ file }) => file);
    expect(offenders).toEqual([]);
  });
});
