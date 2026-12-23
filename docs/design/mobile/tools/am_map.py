#!/usr/bin/env python3
"""English -> Amharic map for design check frames.

Usage: python3 am_map.py strings.json > map.json
strings.json is a JSON list of the English texts found in the frames.
Prints a JSON object {english: amharic} for every string that could be translated from the
catalogs (packages/i18n/messages/en.json and am.json, same keys). Strings that are sample data
(names, dates, amounts) or not in the catalog are left out: keep them as typed.

Matching, in order:
1. exact catalog value;
2. a string made of parts joined by " · ": each part translated on its own (untranslated parts kept);
3. a catalog value with ICU placeholders ({name}) used as a template: the literal text must match
   and have at least 4 letters; placeholder values are copied unchanged, never translated.
"""
import json, re, sys, os

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '../../../..'))
en = json.load(open(os.path.join(ROOT, 'packages/i18n/messages/en.json')))
am = json.load(open(os.path.join(ROOT, 'packages/i18n/messages/am.json')))


def flat(o, p=()):
    if isinstance(o, dict):
        for k, v in o.items():
            yield from flat(v, p + (k,))
    else:
        yield p, o


def get(o, path):
    for k in path:
        if not isinstance(o, dict) or k not in o:
            return None
        o = o[k]
    return o if isinstance(o, str) else None


pairs = {}
templates = []
for path, v in flat(en):
    if not isinstance(v, str) or not v.strip():
        continue
    a = get(am, path)
    if not a or '{' in v and re.search(r'\{[^}]*,\s*(plural|select)', v):
        continue
    pairs.setdefault(v, a)
    if '{' in v:
        lit = re.sub(r'\{[^}]+\}', '', v)
        if len(re.findall(r'[A-Za-z]', lit)) >= 4:
            names = re.findall(r'\{([^}]+)\}', v)
            rx = '^' + re.sub(r'\\\{[^}]+\\\}', '(.+?)', re.escape(v)) + '$'
            templates.append((len(lit), rx, names, a))
templates.sort(key=lambda t: -t[0])


def one(s):
    if s in pairs:
        return pairs[s]
    for _, rx, names, a in templates:
        m = re.match(rx, s)
        if m:
            out = a
            for n, val in zip(names, m.groups()):
                out = out.replace('{' + n + '}', val)
            if '{' not in out:
                return out
    return None


def translate(s):
    t = one(s)
    if t:
        return t
    if ' · ' in s:
        parts = s.split(' · ')
        tr = [one(p) for p in parts]
        if any(tr):
            return ' · '.join(t or p for p, t in zip(parts, tr))
    return None


strings = json.load(open(sys.argv[1]))
res = {}
for s in strings:
    t = translate(s)
    if t and t != s:
        res[s] = t
json.dump(res, sys.stdout, ensure_ascii=False, indent=0)
