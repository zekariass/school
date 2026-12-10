import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'tutor-inquiries'), join(SRC, 'components', 'tutor-inquiries'), join(SRC, 'app', 'tutor-inquiries')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const read = (...parts: string[]) => readFileSync(join(SRC, ...parts), 'utf8');
const offenders = (pattern: RegExp) => files.filter((file) => pattern.test(readFileSync(file, 'utf8'))).map((file) => file.slice(SRC.length));

describe('tutor inquiry privacy', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(20);
  });

  it('writes nothing to the phone and logs nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|@\/lib\/sync|\bconsole\./)).toEqual([]);
  });

  it('is text only: no link, no photo, no file, no contact detail turned into something that opens', () => {
    expect(offenders(/LinkedText|messageSegments|Linking|WebBrowser|<WebView|mailto:|tel:|expo-image-picker|expo-camera|expo-document-picker|use-message-photos|FeedImage/)).toEqual([]);
    // a keyboard or a text view must not turn what it reads into links
    expect(offenders(/dataDetectorTypes="(?!none")|dataDetectorType=/)).toEqual([]);
  });

  it('puts only an id into a route', () => {
    const bad: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of readFileSync(file, 'utf8').matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && name !== 'inquiryId' && name !== 'tutorId') bad.push(name);
        }
      }
    }
    expect(bad).toEqual([]);
    expect(offenders(/router\.(push|replace)\(`/)).toEqual([]);
  });

  it('never uses a title, a toast or the document title for what was said', () => {
    expect(offenders(/generateMetadata|document\.title|Toast/)).toEqual([]);
  });

  it('sends an Idempotency-Key on the first message only', () => {
    const requests = read('lib', 'tutor-inquiries', 'requests.ts');
    expect(requests.match(/Idempotency-Key/g)).toHaveLength(2); // the comment and the one header of `startInquiry`
    expect(requests.match(/headers:/g)).toHaveLength(1);
    expect(requests.match(/api\.POST\('\/api\/v1\/tutor-inquiries'/g)).toHaveLength(1);
  });

  it('keeps its private root out of the persisted cache and wipes it with the session', () => {
    expect(read('lib', 'query', 'persistence.ts')).toMatch(/isPersistableTutorInquiryQuery\(queryKey\)/);
    const session = read('lib', 'session', 'session-provider.tsx');
    expect(session.match(/clearTutorInquiryMemory\(queryClient\)/g)).toHaveLength(2); // sign-out and the end of the session
    expect(read('lib', 'tutor-inquiries', 'runtime.ts')).toMatch(/outbox\.clear\(\);[\s\S]*removeQueries/);
  });

  it('is on the realtime doorbell', () => {
    const realtime = read('lib', 'notifications', 'use-realtime.ts');
    expect(realtime).toMatch(/handleInquiryDoorbell\(queryClient, bell\)/);
    expect(realtime).toMatch(/catchUpInquiriesAfterReconnect\(queryClient\)/);
  });

  it('shows the conversation only through the API: no policy decided on the phone', () => {
    const screen = read('app', 'tutor-inquiries', '[inquiryId].tsx');
    expect(screen).toMatch(/view\.canClose/);
    expect(screen).toMatch(/view\.canBlock/);
    expect(read('lib', 'tutor-inquiries', 'model.ts')).toMatch(/view\.canPost/);
  });
});
