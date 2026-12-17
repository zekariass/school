import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';

import ts from 'typescript';
import { describe, expect, it, vi } from 'vitest';

// These tests parse every source file; a busy machine (the whole monorepo test run) needs more than five seconds.
vi.setConfig({ testTimeout: 30_000 });

/**
 * Low-data rules of M14c that are cheap to keep by reading the source: every list request is bounded, and only the viewers ask for
 * the MEDIUM rendition. (The data saver's own rules are in `lib/data-saver/rules.test.ts`.)
 */

const SRC = join(__dirname, '..', '..');

function sources(dir: string, pattern: RegExp): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path, pattern);
    return pattern.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const rel = (file: string) => relative(SRC, file).replaceAll('\\', '/');

describe('every list request is bounded', () => {
  const spec = JSON.parse(readFileSync(join(SRC, '..', '..', '..', 'packages', 'api-client', 'openapi', 'openapi.json'), 'utf8')) as {
    paths: Record<string, { get?: { parameters?: { name?: string }[] } }>;
  };
  const paged = new Set(Object.entries(spec.paths).filter(([, ops]) => ops.get?.parameters?.some((p) => p.name === 'limit')).map(([path]) => path));

  it('knows the endpoints that take a limit', () => {
    expect(paged.size).toBeGreaterThan(40);
    expect(paged.has('/api/v1/me/feed')).toBe(true);
  });

  it('passes a limit (or a page-size helper) in every GET of such an endpoint', () => {
    const offenders: string[] = [];
    let checked = 0;
    for (const file of sources(SRC, /\.tsx?$/)) {
      const source = ts.createSourceFile(file, readFileSync(file, 'utf8'), ts.ScriptTarget.Latest, true);
      const visit = (node: ts.Node) => {
        if (ts.isCallExpression(node) && node.expression.getText() === 'api.GET') {
          const [path, options] = node.arguments;
          if (path && ts.isStringLiteralLike(path) && paged.has(path.text)) {
            checked += 1;
            if (!options || !/\blimit\b|\bpage\(|PAGE|Page\(/.test(options.getText())) {
              offenders.push(`${rel(file)}:${source.getLineAndCharacterOfPosition(node.getStart()).line + 1} ${path.text}`);
            }
          }
        }
        ts.forEachChild(node, visit);
      };
      visit(source);
    }
    expect(checked).toBeGreaterThan(25);
    expect(offenders).toEqual([]);
  });

  it('keeps the page sizes small (no list asks for more than 100 rows, except the calendar window)', () => {
    const sizes: [string, number][] = [];
    for (const file of sources(SRC, /\.ts$/)) {
      for (const match of readFileSync(file, 'utf8').matchAll(/\b(?:const|let)\s+([A-Z_]*(?:PAGE|PAGE_SIZE|PAGE_LIMIT)[A-Z_]*)\s*=\s*(\d+)/g)) {
        sizes.push([`${rel(file)} ${match[1]}`, Number(match[2])]);
      }
    }
    expect(sizes.length).toBeGreaterThan(8);
    expect(sizes.filter(([name, size]) => size > 100 && !name.startsWith('lib/calendar/keys.ts'))).toEqual([]);
  });
});

describe('only the viewers ask for the MEDIUM rendition', () => {
  /** Full-screen or one-picture-per-row viewers: the photo and story viewers and the portfolio gallery, the assignment's files (and `Avatar`, which asks MEDIUM only above 160 pt, a profile page). */
  const VIEWERS = new Set(['components/feed/photo-viewer.tsx', 'components/feed/story-viewer.tsx', 'components/portfolio/media-gallery.tsx', 'components/assignments/files-view.tsx', 'components/library/resource-viewer.tsx', 'components/avatar.tsx']);

  it('no list cell requests MEDIUM', () => {
    const offenders = sources(SRC, /\.tsx?$/)
      .filter((file) => /variant=["']MEDIUM["']|useMediaUrl\([^)]*'MEDIUM'/.test(readFileSync(file, 'utf8')))
      .map(rel)
      .filter((file) => !VIEWERS.has(file));
    expect(offenders).toEqual([]);
  });

  it('every viewer that asks for MEDIUM also offers the data saver\'s "Load full quality" (or passes fullQuality on)', () => {
    const offenders = [...VIEWERS]
      .filter((file) => file !== 'components/avatar.tsx')
      .filter((file) => !/fullQuality=\{/.test(readFileSync(join(SRC, file), 'utf8')));
    expect(offenders).toEqual([]);
  });

  it('children\'s photos stay out of the disk cache: FeedImage is memory only, whatever the data saver says', () => {
    const feedImage = readFileSync(join(SRC, 'components', 'feed', 'feed-image.tsx'), 'utf8');
    expect(feedImage).toMatch(/cachePolicy="memory"/);
    expect(feedImage).not.toMatch(/cachePolicy="(disk|memory-disk)"/);
  });
});
