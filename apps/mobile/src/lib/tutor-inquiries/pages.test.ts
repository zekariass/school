import { describe, expect, it } from 'vitest';

import { MessageOutbox, type OutboxEntry, type SendOutcome } from '@/lib/messaging/outbox';

import { buildTimeline, clearUnread, compareNewestFirst, flattenMessages, incomingFromOthers, mergeLatest, upsertMessage, type MessageData } from './pages';
import type { InquiryMessage, InquirySummary, SendResult } from './types';

const message = (id: string, at: string, extra: Partial<InquiryMessage> = {}): InquiryMessage => ({
  id,
  mine: false,
  noticeKinds: [],
  safetyNotice: false,
  senderRole: 'TUTOR',
  sentAt: at,
  status: 'SENT',
  body: `text ${id}`,
  ...extra,
});

const m1 = message('a', '2026-12-01T10:00:00Z');
const m2 = message('b', '2026-12-01T10:05:00Z');
const m3 = message('c', '2026-12-01T10:10:00Z');

describe('the message pages', () => {
  it('order newest first, ties by id', () => {
    expect([m1, m3, m2].sort(compareNewestFirst).map((m) => m.id)).toEqual(['c', 'b', 'a']);
  });
  it('flatten with each id once', () => {
    const data: MessageData = { pages: [{ items: [m3, m2], nextCursor: 'x' }, { items: [m2, m1] }], pageParams: [undefined, 'x'] };
    expect(flattenMessages(data).map((m) => m.id)).toEqual(['c', 'b', 'a']);
  });
  it('put the answer of a send in place once, however often it arrives', () => {
    const data: MessageData = { pages: [{ items: [m2, m1] }], pageParams: [undefined] };
    const once = upsertMessage(data, m3);
    expect(flattenMessages(once).map((m) => m.id)).toEqual(['c', 'b', 'a']);
    expect(flattenMessages(upsertMessage(once, m3))).toHaveLength(3);
    expect(flattenMessages(upsertMessage(undefined, m1))).toHaveLength(1);
  });
  it('replace a message that changed (hidden by a moderator)', () => {
    const data: MessageData = { pages: [{ items: [m2, m1] }], pageParams: [undefined] };
    const hidden = upsertMessage(data, { ...m2, status: 'HIDDEN' });
    expect(flattenMessages(hidden)[0]).toMatchObject({ id: 'b', status: 'HIDDEN' });
  });
  it('fold a fresh newest page in without losing older ones, and restart when nothing overlaps', () => {
    const data: MessageData = { pages: [{ items: [m2, m1] }], pageParams: [undefined] };
    expect(flattenMessages(mergeLatest(data, { items: [m3, m2] })).map((m) => m.id)).toEqual(['c', 'b', 'a']);
    const far = message('z', '2026-12-05T10:00:00Z');
    expect(flattenMessages(mergeLatest(data, { items: [far] })).map((m) => m.id)).toEqual(['z']);
  });
  it('clear the unread count of one inquiry', () => {
    const row = (id: string, unread: number) => ({ id, unread }) as InquirySummary;
    const data = { pages: [{ items: [row('i1', 2), row('i2', 1)] }], pageParams: [undefined] };
    expect(clearUnread(data, 'i1')!.pages[0]!.items.map((r) => r.unread)).toEqual([0, 1]);
    expect(clearUnread(data, 'nope')).toBe(data);
  });
  it('tell which messages are new and from the other side', () => {
    expect(incomingFromOthers([m1], [m2, m1]).map((m) => m.id)).toEqual(['b']);
    expect(incomingFromOthers([m1], [message('d', '2026-12-01T11:00:00Z', { mine: true }), m1])).toEqual([]);
  });
  it('put unsent messages above the stored ones, newest first', () => {
    const entry = (n: number): OutboxEntry => ({ clientMessageId: `c${n}`, conversationId: 'i', body: `b${n}`, mediaIds: [], replyToMessageId: undefined, createdAt: n, seq: n, status: 'queued', attempts: 0, nextAttemptAt: undefined, problem: undefined, gaveUp: false });
    expect(buildTimeline([m2, m1], [entry(1), entry(2)]).map((item) => item.key)).toEqual(['pending-c2', 'pending-c1', 'b', 'a']);
  });
});

describe('the memory-only outbox of the tutor inquiries', () => {
  function build(script: SendOutcome<SendResult>[]) {
    const sent: { id: string; clientMessageId: string; body: string }[] = [];
    const timers: (() => void)[] = [];
    let now = 0;
    const accepted = (clientMessageId: string): SendResult => ({ created: true, message: message(`m-${clientMessageId}`, '2026-12-01T10:00:00Z', { mine: true }) });
    const outbox = new MessageOutbox<SendResult>({
      transport: {
        async send(entry) {
          sent.push({ id: entry.conversationId, clientMessageId: entry.clientMessageId, body: entry.body });
          return script.shift() ?? { kind: 'sent', result: accepted(entry.clientMessageId) };
        },
      },
      now: () => now,
      scheduler: { set: (fn) => timers.push(fn), clear: () => undefined },
      random: () => 0,
    });
    return { outbox, sent, timers, advance: (ms: number) => (now += ms) };
  }
  const flush = () => new Promise((resolve) => setTimeout(resolve, 0));

  it('retries a message that did not arrive with the same client id, and never sends it twice once accepted', async () => {
    const { outbox, sent, timers } = build([{ kind: 'retry' }]);
    const entry = outbox.enqueue({ clientMessageId: 'cm1', conversationId: 'inq1', body: 'Hello' });
    await flush();
    expect(outbox.entriesOf('inq1')[0]!.status).toBe('waiting');
    timers.shift()!();
    await flush();
    expect(sent.map((s) => s.clientMessageId)).toEqual([entry.clientMessageId, entry.clientMessageId]);
    expect(sent.every((s) => s.id === 'inq1' && s.body === 'Hello')).toBe(true);
    await flush();
    expect(outbox.hasUnsent()).toBe(false);
  });
  it('sends the messages of one inquiry in the order they were written', async () => {
    const { outbox, sent, timers } = build([{ kind: 'retry' }]);
    outbox.enqueue({ clientMessageId: 'one', conversationId: 'inq1', body: '1' });
    outbox.enqueue({ clientMessageId: 'two', conversationId: 'inq1', body: '2' });
    await flush();
    expect(sent.map((s) => s.clientMessageId)).toEqual(['one']);
    timers.shift()!();
    await flush();
    await flush();
    expect(sent.map((s) => s.clientMessageId)).toEqual(['one', 'one', 'two']);
  });
  it('keeps the API\'s sentence for a final refusal (a closed conversation) and sends nothing more by itself', async () => {
    const { outbox, sent } = build([{ kind: 'final', problem: { status: 409, code: 'messaging.conversation_closed', detail: 'Closed.' } }]);
    outbox.enqueue({ clientMessageId: 'cm', conversationId: 'inq1', body: 'x' });
    await flush();
    const [entry] = outbox.entriesOf('inq1');
    expect(entry).toMatchObject({ status: 'failed', problem: { detail: 'Closed.' } });
    expect(sent).toHaveLength(1);
  });
  it('forgets everything at sign-out', async () => {
    const { outbox } = build([{ kind: 'retry' }]);
    outbox.enqueue({ clientMessageId: 'cm', conversationId: 'inq1', body: 'secret words' });
    await flush();
    outbox.clear();
    expect(outbox.getSnapshot()).toEqual([]);
    expect(outbox.hasUnsent()).toBe(false);
  });
});
