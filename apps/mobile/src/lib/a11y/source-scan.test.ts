import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';

import { describe, expect, it, vi } from 'vitest';

import { scanSource } from './jsx-scan';

// These tests parse every source file; a busy machine (the whole monorepo test run) needs more than five seconds.
vi.setConfig({ testTimeout: 30_000 });

const SRC = join(__dirname, '..', '..');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.tsx$/.test(name) ? [path] : [];
  });
}

const files = sources(SRC);
const rel = (file: string) => relative(SRC, file);

describe('scanner', () => {
  const rules = (code: string) => scanSource('x.tsx', code).map((finding) => finding.rule);

  it('flags a Pressable without a role', () => {
    expect(rules('const a = <Pressable onPress={f}><Text>x</Text></Pressable>;')).toEqual(['pressable-role']);
  });

  it('flags an icon-only Pressable without a label, and accepts one with a label', () => {
    expect(rules('const a = <Pressable accessibilityRole="button" onPress={f}><SymbolView name="x" /></Pressable>;')).toEqual(['pressable-label']);
    expect(rules('const a = <Pressable accessibilityRole="button" accessibilityLabel={t("x")} onPress={f}><SymbolView name="x" /></Pressable>;')).toEqual([]);
  });

  it('accepts text, a string, a value or a Button as the readable content', () => {
    expect(rules('const a = <Pressable role="button"><Text>x</Text></Pressable>;')).toEqual([]);
    expect(rules('const a = <Pressable role="button">label</Pressable>;')).toEqual([]);
    expect(rules('const a = <Pressable role="button">{children}</Pressable>;')).toEqual([]);
    expect(rules('const a = <Pressable role="button"><Chip>{label}</Chip></Pressable>;')).toEqual([]);
  });

  it('gives the benefit of the doubt to spread props and to elements hidden from screen readers', () => {
    expect(rules('const a = <Pressable {...props}><SymbolView name="x" /></Pressable>;')).toEqual([]);
    expect(rules('const a = <Pressable accessible={false} onPress={f}><View /></Pressable>;')).toEqual([]);
  });

  it('flags a picture, an input and a switch nobody can name', () => {
    expect(rules('const a = <Image source={s} />;')).toEqual(['image-label']);
    expect(rules('const a = <Image source={s} accessible={false} />;')).toEqual([]);
    expect(rules('const a = <TextInput value={v} />;')).toEqual(['input-label']);
    expect(rules('const a = <TextInput accessibilityLabel="x" />;')).toEqual([]);
    expect(rules('const a = <Switch value={v} />;')).toEqual(['switch-label']);
  });
});

describe('accessibility of the screens (static)', () => {
  it('finds the screens', () => {
    expect(files.length).toBeGreaterThan(150);
  });

  it('every Pressable has a role', () => {
    const offenders = files.flatMap((file) => scanSource(file, readFileSync(file, 'utf8')).filter((f) => f.rule === 'pressable-role').map((f) => `${rel(file)}:${f.line}`));
    expect(offenders).toEqual([]);
  });

  it('every Pressable that shows no text (an icon only) has an accessibility label', () => {
    const offenders = files.flatMap((file) => scanSource(file, readFileSync(file, 'utf8')).filter((f) => f.rule === 'pressable-label').map((f) => `${rel(file)}:${f.line}`));
    expect(offenders).toEqual([]);
  });

  it('every picture is labelled or hidden from screen readers, every input and switch has a label', () => {
    const offenders = files.flatMap((file) =>
      scanSource(file, readFileSync(file, 'utf8'))
        .filter((f) => f.rule === 'image-label' || f.rule === 'input-label' || f.rule === 'switch-label')
        .map((f) => `${rel(file)}:${f.line} ${f.rule}`),
    );
    expect(offenders).toEqual([]);
  });
});

describe('dynamic type', () => {
  /**
   * Text that opts out of scaling (`allowFontScaling={false}`) is only for glyphs that live inside a fixed-size shape: initials in
   * a round avatar or class tile, the numbers in a points bubble, a countdown dial. Reading text must scale with the system setting.
   * A new entry here needs the same reason.
   */
  const FIXED_SHAPE_TEXT = new Set([
    'app/class/[classId]/student/[studentId]/code.tsx',
    'components/avatar.tsx',
    'components/class-card.tsx',
    'components/feed/story-strip.tsx',
    'components/points/points-grid.tsx',
    'components/points/points-section.tsx',
    'components/toolkit/groups-panel.tsx',
    'components/toolkit/timer-panel.tsx',
  ]);

  it('only fixed-shape glyphs opt out of font scaling', () => {
    const offenders = files.filter((file) => /allowFontScaling=\{false\}/.test(readFileSync(file, 'utf8'))).map(rel).filter((file) => !FIXED_SHAPE_TEXT.has(file.replaceAll('\\', '/')));
    expect(offenders).toEqual([]);
  });

  it('no screen draws text with a bare react-native Text (the shared Text carries the font, the caps and the script)', () => {
    const offenders = files.filter((file) => /import\s*\{[^}]*\bText\b[^}]*\}\s*from\s*'react-native'/.test(readFileSync(file, 'utf8'))).map(rel);
    expect(offenders.filter((file) => file !== 'components/ui/text.tsx')).toEqual([]);
  });
});

describe('fonts follow the script of the language', () => {
  const all = (dir: string): string[] =>
    readdirSync(dir).flatMap((name) => {
      const path = join(dir, name);
      if (statSync(path).isDirectory()) return all(path);
      return /\.tsx?$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
    });

  it('no font family is written in a screen: it comes from the theme (`text(variant).fontFamily`, which picks Inter and Schibsted Grotesk or Noto Sans Ethiopic by script)', () => {
    const offenders = all(SRC)
      .filter((file) => rel(file).replaceAll('\\', '/') !== 'lib/theme/typography.ts')
      .flatMap((file) =>
        readFileSync(file, 'utf8')
          .split('\n')
          .map((line, index) => ({ line, at: `${rel(file)}:${index + 1}` }))
          .filter(({ line }) => /\bfontFamily\s*:/.test(line) && !/\btext\(|textStyle\(|labelFontFamily|theme\.text\(/.test(line))
          .map(({ at }) => at),
      );
    expect(offenders).toEqual([]);
  });

  it('every TextInput of a screen sets the themed font (the shared TextField does through text(\'body\'))', () => {
    const offenders = files
      .filter((file) => /<TextInput\b/.test(readFileSync(file, 'utf8')) && !/text\('body'\)|textStyle\('body'\)/.test(readFileSync(file, 'utf8')))
      .map(rel);
    expect(offenders).toEqual([]);
  });
});

describe('reduced motion', () => {
  const ANIMATED = /from 'react-native-reanimated'|\bAnimated\.(timing|spring|loop|Value)|LayoutAnimation|\bwith(Timing|Spring|Repeat|Sequence)\(|transition=\{|animationType=/;
  const AWARE = /useReduceMotion|isReduceMotionEnabled|ReduceMotion|reduceMotion/;
  /** Animate only when told to by a screen that reads the setting (the points screen passes `animate={!reduceMotion}`). */
  const DRIVEN_BY_PROP = new Set(['components/points/points-grid.tsx']);

  it('every file that animates looks at the system reduce-motion setting', () => {
    const offenders = files
      .filter((file) => ANIMATED.test(readFileSync(file, 'utf8')) && !AWARE.test(readFileSync(file, 'utf8')))
      .map(rel)
      .filter((file) => !DRIVEN_BY_PROP.has(file.replaceAll('\\', '/')));
    expect(offenders).toEqual([]);
  });

  it('the screen that drives the points animation reads the setting', () => {
    expect(readFileSync(join(SRC, 'app', 'class', '[classId]', 'points.tsx'), 'utf8')).toMatch(/animate=\{!reduceMotion\}/);
  });
});
