import { describe, expect, it } from 'vitest';

import { PHONE_ONLY_NAMESPACES, catalogFor, messages, missingMessageText, overlayMessages, withoutNamespaces } from './index';
import type { MessageTree } from './fallback';

function leaves(tree: MessageTree, prefix = ''): Map<string, string> {
  const out = new Map<string, string>();
  for (const [key, value] of Object.entries(tree)) {
    const path = prefix ? `${prefix}.${key}` : key;
    if (typeof value === 'string') out.set(path, value);
    else for (const [k, v] of leaves(value, path)) out.set(k, v);
  }
  return out;
}

const en = messages.en as unknown as MessageTree;

describe('overlayMessages', () => {
  const base = { a: { b: 'B', c: { d: 'D' } }, e: 'E' };

  it('keeps the base text for a message the override lacks, at any depth', () => {
    expect(overlayMessages(base, { a: { c: {} } })).toEqual(base);
    expect(overlayMessages(base, {})).toEqual(base);
    expect(overlayMessages(base, undefined)).toEqual(base);
    expect(overlayMessages(base, { a: { b: 'x' } })).toEqual({ a: { b: 'x', c: { d: 'D' } }, e: 'E' });
  });

  it('keeps the base text for an empty or blank message', () => {
    expect(overlayMessages(base, { e: '' }).e).toBe('E');
    expect(overlayMessages(base, { e: '   ' }).e).toBe('E');
  });

  it('keeps the base shape when the override has a group where there is a message, and the reverse', () => {
    expect(overlayMessages(base, { e: { x: 'y' } as unknown as string }).e).toBe('E');
    expect(overlayMessages(base, { a: 'flat' as unknown as MessageTree }).a).toEqual(base.a);
  });

  it('adds nothing that English does not have, and changes neither input', () => {
    const override = { a: { b: 'x', extra: 'no' }, stray: 'no' };
    const copy = JSON.parse(JSON.stringify(override));
    const merged = overlayMessages(base, override);
    expect(merged).not.toHaveProperty('stray');
    expect(merged.a).not.toHaveProperty('extra');
    expect(override).toEqual(copy);
    expect(base.a.b).toBe('B');
  });
});

describe('catalogFor', () => {
  it('has every English message, for every language, including a language that has none of its own', () => {
    for (const locale of Object.keys(messages) as (keyof typeof messages)[]) {
      const catalog = leaves(catalogFor(locale) as unknown as MessageTree);
      for (const [path, text] of leaves(en)) {
        expect(catalog.get(path), `${locale}: ${path}`).toBeTruthy();
        expect(typeof text).toBe('string');
      }
    }
  });

  it('reads English where a language lacks a message (every namespace path)', () => {
    // An Amharic catalog stripped of one message in every namespace: each falls back to the English text.
    const stripped = JSON.parse(JSON.stringify(messages.am)) as MessageTree;
    const removed: string[] = [];
    for (const [namespace, branch] of Object.entries(stripped)) {
      let node: MessageTree | string = branch;
      const path = [namespace];
      while (typeof node !== 'string') {
        const [first] = Object.entries(node);
        if (!first) break;
        path.push(first[0]);
        if (typeof first[1] === 'string') {
          delete node[first[0]];
          removed.push(path.join('.'));
          break;
        }
        node = first[1];
      }
    }
    expect(removed.length).toBeGreaterThanOrEqual(Object.keys(messages.en).length - 1);
    const merged = leaves(overlayMessages(en, stripped));
    const english = leaves(en);
    for (const path of removed) expect(merged.get(path), path).toBe(english.get(path));
  });

  it('uses the language where it has the message', () => {
    expect(leaves(catalogFor('am') as unknown as MessageTree).get('app.name')).toBe(
      leaves(messages.am as unknown as MessageTree).get('app.name'),
    );
  });

  it('is the same object for English and built once for the others', () => {
    expect(catalogFor('en')).toBe(messages.en);
    expect(catalogFor('am')).toBe(catalogFor('am'));
  });
});

describe('what the web leaves out and shows', () => {
  it('drops only the phone-only namespaces', () => {
    const web = withoutNamespaces(messages.en as unknown as MessageTree, PHONE_ONLY_NAMESPACES);
    expect(web).not.toHaveProperty('mobile');
    expect(Object.keys(web)).toHaveLength(Object.keys(messages.en).length - PHONE_ONLY_NAMESPACES.length);
    expect(web).toHaveProperty('school');
  });

  it('shows no key in production and the key in development', () => {
    expect(missingMessageText('school.feed.title', false)).toBe('');
    expect(missingMessageText('school.feed.title', true)).toBe('school.feed.title');
  });
});
