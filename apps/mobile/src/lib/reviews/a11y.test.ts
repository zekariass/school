import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it, vi } from 'vitest';

import { scanSource } from '@/lib/a11y/jsx-scan';

// These tests parse source files; a busy machine (the whole monorepo test run) needs more than five seconds.
vi.setConfig({ testTimeout: 30_000 });

const SRC = join(__dirname, '..', '..');
const DIR = join(SRC, 'components', 'reviews');
const files = [...readdirSync(DIR).filter((name) => /\.tsx$/.test(name)).map((name) => join(DIR, name)), join(SRC, 'app', 'tutor-services', 'reviews.tsx')];
const source = (name: string) => readFileSync(join(DIR, name), 'utf8');

describe('accessibility of the review screens (static)', () => {
  it('finds the screens', () => {
    expect(files.length).toBeGreaterThan(6);
  });

  it('every Pressable has a role and a name, every picture and input is labelled (the shared scan, on these files)', () => {
    const findings = files.flatMap((file) => scanSource(file, readFileSync(file, 'utf8')).map((finding) => `${file.slice(SRC.length)}:${finding.line} ${finding.rule}`));
    expect(findings).toEqual([]);
  });

  it('the star picker is a radio group of radios, each with its own name and a checked state', () => {
    const stars = source('stars.tsx');
    expect(stars).toMatch(/accessibilityRole="radiogroup"/);
    expect(stars).toMatch(/accessibilityRole="radio"/);
    expect(stars).toMatch(/accessibilityLabel=\{t\('mobile\.reviews\.stars\.option', \{ rating: state\.rating \}\)\}/);
    expect(stars).toMatch(/accessibilityState=\{\{ checked: state\.checked \}\}/);
    expect(stars).toMatch(/accessibilityLabel=\{legend\}/);
  });

  it('every star target is at least 44 pt (the theme\'s target, never less), and the stars themselves are decoration', () => {
    const stars = source('stars.tsx');
    expect(stars).toMatch(/const target = starTarget\(minTouchTarget\)/);
    expect(stars).toMatch(/width: target, height: target/);
    // The display row is one picture with a text alternative; its five stars are hidden from screen readers.
    expect(stars).toMatch(/accessibilityRole="image"/);
    expect(stars).toMatch(/accessibilityElementsHidden/);
  });

  it('a picker error is announced (iOS ignores live regions)', () => {
    const stars = source('stars.tsx');
    expect(stars).toMatch(/useAnnounce\(error\)/);
    expect(stars).toMatch(/accessibilityLiveRegion="polite"/);
  });

  it('a state is never told by colour alone: a full star and an empty one are different shapes', () => {
    const stars = source('stars.tsx');
    expect(stars).toMatch(/ios: filled \? 'star\.fill' : 'star'/);
    expect(stars).toMatch(/android: filled \? 'star' : 'star_border'/);
  });

  it('text never opts out of font scaling and no screen draws a bare react-native Text', () => {
    for (const file of files) {
      const text = readFileSync(file, 'utf8');
      expect(text, file).not.toMatch(/allowFontScaling=\{false\}/);
      expect(text, file).not.toMatch(/import\s*\{[^}]*\bText\b[^}]*\}\s*from\s*'react-native'/);
    }
  });

  it('nothing animates (the screens draw no motion of their own)', () => {
    for (const file of files) expect(readFileSync(file, 'utf8'), file).not.toMatch(/react-native-reanimated|Animated\.|LayoutAnimation|withTiming|withSpring/);
  });

  it('every text field has a label and a hint that says the limit', () => {
    for (const name of ['rate-sheet.tsx', 'tutor-reviews-view.tsx']) {
      const text = source(name);
      expect(text, name).toMatch(/<TextField\s+label=/);
      expect(text, name).toMatch(/hint=\{t\('mobile\.reviews\.(rate\.hint|tutor\.replyHint)', \{ count: codePointCount\(text\), max: REVIEW_TEXT_MAX \}\)\}/);
    }
  });

  it('a failed send is announced (the problem banner announces itself)', () => {
    for (const name of ['rate-sheet.tsx', 'tutor-reviews-view.tsx', 'review-panel.tsx']) expect(source(name), name).toMatch(/<ProblemBanner/);
  });
});
