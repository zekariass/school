// Shared parts of the multi-school verification (`npm run check:multi-school`, docs/as-built/multi-school-verification.md):
// the OpenAPI operations, the people of both demo schools, the crawl that harvests a school's ids, the example values for
// bodies and the leak tests. DEVELOPMENT ONLY: it talks to a local API with real tokens (assertLocalApi) and writes to the
// victim school only through requests that must be refused.
import { readFileSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createClient } from '../lib/seed-client.mjs';
import { phoneOf, STAFF as SUNRISE_STAFF } from '../demo/cast.mjs';
import { HILL, hillPersonas } from '../demo/second-school.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
export const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g;
const isUuid = (s) => typeof s === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(s);

export function loadSpec() {
  const spec = JSON.parse(readFileSync(join(HERE, '..', '..', '..', 'packages', 'api-client', 'openapi', 'openapi.json'), 'utf8'));
  const schemas = spec.components?.schemas ?? {};
  const deref = (s, depth = 0) => {
    if (!s || depth > 12) return s;
    if (s.$ref) return deref(schemas[s.$ref.split('/').pop()], depth + 1);
    return s;
  };
  const ops = [];
  for (const [rawPath, item] of Object.entries(spec.paths)) {
    const path = rawPath.replace(/^\/api\/v1/, '');
    for (const method of ['get', 'post', 'put', 'patch', 'delete']) {
      const op = item[method];
      if (!op) continue;
      const params = [...(item.parameters ?? []), ...(op.parameters ?? [])].map((p) => ({ ...p, schema: deref(p.schema) ?? {} }));
      const bodyRef = op.requestBody?.content?.['application/json']?.schema;
      ops.push({
        method: method.toUpperCase(),
        path,
        params,
        pathParams: params.filter((p) => p.in === 'path').map((p) => p.name),
        query: params.filter((p) => p.in === 'query'),
        body: bodyRef ? { schema: bodyRef, required: !!op.requestBody?.required } : undefined,
        bodyContent: Object.keys(op.requestBody?.content ?? {}),
        id: `${method.toUpperCase()} ${path}`,
      });
    }
  }
  return { ops, deref, schemas };
}

/** The static segment before each path parameter: classes -> classId, so that a bare `{id}` and a list's `id` can be named. */
export function segmentParams(ops) {
  const map = {};
  for (const o of ops) {
    const segs = o.path.split('/').filter(Boolean);
    for (let i = 1; i < segs.length; i++) {
      const m = /^\{(\w+)\}$/.exec(segs[i]);
      if (m && m[1] !== 'id' && !/^\{/.test(segs[i - 1])) map[segs[i - 1]] ??= m[1];
    }
  }
  return map;
}

const singular = (w) => (w.endsWith('ies') ? `${w.slice(0, -3)}y` : w.endsWith('ses') ? w.slice(0, -2) : w.endsWith('s') ? w.slice(0, -1) : w);
const camel = (w) => w.replace(/-([a-z])/g, (_, ch) => ch.toUpperCase());

/** Name of the pool a bare `id` of a list found under a path (or an array key) belongs to. */
export function poolNameForSegment(segMap, seg) {
  return segMap[seg] ?? `${camel(singular(seg))}Id`;
}

/** Everything of the two schools the checks need: people (with phones or class codes) and ids. */
export function createWorld({ api, log, sessionFile, cacheState }) {
  const c = createClient({ api, log, sessionFile });
  return { c, api };
}

/** The phones of both schools' people (the cast files of the seeds), without any secret: tokens come from the client. */
export function personasOf(dial, platformPhone) {
  const sun = (k) => phoneOf(dial, SUNRISE_STAFF[k].n);
  const hill = hillPersonas(dial);
  return {
    platform: { who: platformPhone, label: 'platform administrator' },
    sunrise: {
      admin: { who: sun('admin'), label: 'Sunrise administrator' },
      fm: { who: sun('fm1'), label: 'Sunrise finance manager' },
      bursar: { who: sun('bursar'), label: 'Sunrise bursar' },
      teacher: { who: sun('t5a'), label: 'Sunrise teacher 5A' },
      guardian: { who: phoneOf(dial, 21), label: 'Sunrise guardian (Almaz)' },
    },
    hillview: {
      admin: { who: hill.admin, label: 'Hillview administrator' },
      fm: { who: hill.fm, label: 'Hillview finance manager' },
      bursar: { who: hill.bursar, label: 'Hillview bursar' },
      teacher: { who: hill.t6a, label: 'Hillview teacher 6A' },
      guardian: { who: hill.h1, label: 'Hillview guardian (Kebede)' },
    },
    shared: {
      teacher: { who: hill.t6b, label: 'Rahel Abebe (teacher in both)' },
      guardian: { who: phoneOf(dial, 25), label: 'Fatuma Yusuf (guardian in both)' },
      staffParent: { who: phoneOf(dial, 9), label: 'Kidus Tilahun (Sunrise teacher, Hillview guardian)' },
    },
  };
}

export function readClassCodes(schoolId) {
  const file = join(HERE, '..', '..', '..', 'node_modules', '.cache', 'seed-demo', 'state.json');
  try {
    return existsSync(file) ? JSON.parse(readFileSync(file, 'utf8'))[schoolId]?.classCodes ?? {} : {};
  } catch {
    return {};
  }
}

/** Every uuid string anywhere in a JSON value. */
export function uuidsIn(value, into = new Set()) {
  const text = typeof value === 'string' ? value : JSON.stringify(value ?? '');
  for (const m of text.matchAll(UUID)) into.add(m[0]);
  return into;
}

const NAME_KEYS = new Set(['displayName', 'name', 'title', 'givenName', 'familyName', 'studentName', 'guardianName', 'teacherName', 'cashierName', 'reference', 'invoiceNumber', 'receiptNumber', 'number']);

/** Visits a JSON value; calls `onId(poolName, uuid)` for every id and `onName(text)` for every name-like string. */
export function walk(value, hint, { onId, onName, segMap }, depth = 0) {
  if (depth > 9 || value == null) return;
  if (Array.isArray(value)) {
    for (const v of value) walk(v, hint, { onId, onName, segMap }, depth + 1);
    return;
  }
  if (typeof value !== 'object') return;
  for (const [k, v] of Object.entries(value)) {
    if (typeof v === 'string') {
      if (isUuid(v)) {
        if (k === 'id') onId(hint, v);
        else if (/Id$/.test(k)) onId(k, v);
      } else if (NAME_KEYS.has(k) && v.length >= 5 && v.length < 80) onName?.(v);
    } else if (v && typeof v === 'object') {
      walk(v, k === 'items' || k === 'results' || k === 'content' ? hint : poolNameForSegment(segMap, camel(k)), { onId, onName, segMap }, depth + 1);
    }
  }
}

/** An example value for a schema; ids come from `pickId(name)`. */
export function example(schema, name, { deref, pickId }, depth = 0) {
  const s = deref(schema) ?? {};
  if (depth > 5) return undefined;
  if (s.enum) return s.enum[0];
  if (s.allOf) return example(s.allOf[0], name, { deref, pickId }, depth + 1);
  if (s.oneOf) return example(s.oneOf[0], name, { deref, pickId }, depth + 1);
  if (s.anyOf) return example(s.anyOf[0], name, { deref, pickId }, depth + 1);
  switch (s.type) {
    case 'string':
      if (s.format === 'uuid' || /Id$/.test(name ?? '')) return pickId(name);
      if (s.format === 'date') return '2026-12-10';
      if (s.format === 'date-time') return '2026-12-10T08:00:00Z';
      if (/phone/i.test(name ?? '')) return '+251911999999';
      if (/email/i.test(name ?? '')) return 'attacker@example.org';
      return 'x'.repeat(Math.max(s.minLength ?? 1, 3));
    case 'integer':
    case 'number':
      return Math.max(s.minimum ?? 1, 1);
    case 'boolean':
      return false;
    case 'array': {
      const item = example(s.items, name, { deref, pickId }, depth + 1);
      return item === undefined ? [] : [item];
    }
    case 'object':
    default: {
      if (!s.properties) return s.type === 'object' || !s.type ? {} : undefined;
      const out = {};
      const required = new Set(s.required ?? []);
      for (const [k, v] of Object.entries(s.properties)) {
        if (required.has(k) || /Id$/.test(k)) {
          const val = example(v, k, { deref, pickId }, depth + 1);
          if (val !== undefined) out[k] = val;
        }
      }
      return out;
    }
  }
}

export const randomUuid = () => crypto.randomUUID();
