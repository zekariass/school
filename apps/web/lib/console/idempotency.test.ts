import { describe, expect, it } from "vitest";
import { attemptFor, createAttemptTracker, keepAttemptAfter } from "./idempotency";

describe("one Idempotency-Key per user action", () => {
  let n = 0;
  const newKey = () => `k${++n}`;

  it("keeps the key of the same request and renews it when the request changes", () => {
    const first = attemptFor(null, '{"a":1}', newKey);
    expect(attemptFor(first, '{"a":1}', newKey)).toBe(first);
    const changed = attemptFor(first, '{"a":2}', newKey);
    expect(changed.key).not.toBe(first.key);
    expect(changed.fingerprint).toBe('{"a":2}');
  });

  it("keeps an attempt after a failure only when the server may have received it", () => {
    expect(keepAttemptAfter(undefined)).toBe(true);
    expect(keepAttemptAfter(503)).toBe(true);
    expect(keepAttemptAfter(400)).toBe(false);
    expect(keepAttemptAfter(422)).toBe(false);
    expect(keepAttemptAfter(429)).toBe(false);
  });
});

describe("the attempt a form is on", () => {
  const tracker = () => {
    let n = 0;
    return createAttemptTracker(() => `key${++n}`);
  };

  it("retries the same body with the same key, also after a lost answer or a 5xx", () => {
    const attempt = tracker();
    const first = attempt.begin('{"name":"Sara"}');
    attempt.failed(undefined);
    expect(attempt.begin('{"name":"Sara"}')).toBe(first);
    attempt.failed(503);
    expect(attempt.begin('{"name":"Sara"}')).toBe(first);
  });

  it("renews the key when the body changes before a retry", () => {
    const attempt = tracker();
    const first = attempt.begin('{"name":"Sara"}');
    attempt.failed(503);
    const second = attempt.begin('{"name":"Sarah"}');
    expect(second).not.toBe(first);
    // Going back to the first body is a new action too: the server may have kept the first.
    expect(attempt.begin('{"name":"Sara"}')).not.toBe(first);
  });

  it("starts over after a success and after the API's refusal", () => {
    const attempt = tracker();
    const first = attempt.begin('{"a":1}');
    attempt.succeeded();
    const second = attempt.begin('{"a":1}');
    expect(second).not.toBe(first);
    attempt.failed(422);
    expect(attempt.begin('{"a":1}')).not.toBe(second);
  });
});
