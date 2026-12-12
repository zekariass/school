import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { MutationObserver, QueryClient } from '@tanstack/query-core';
import { describe, expect, it, vi } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { closeWithdraw, withdrawOptions } from './withdraw';

const refusal = () => new ApiRequestError(409, { type: 'about:blank', title: 'x', detail: 'Platform finance has already taken this request in.', status: 409 } as never);

describe('withdrawing a request', () => {
  it('keeps a refusal readable: the list is not read again while the sheet shows it', async () => {
    const refresh = vi.fn(async () => undefined);
    const close = vi.fn();
    const observer = new MutationObserver(
      new QueryClient(),
      withdrawOptions(
        async () => {
          throw refusal();
        },
        { close, refresh },
      ),
    );
    await observer.mutate(undefined).catch(() => undefined);
    const state = observer.getCurrentResult();
    expect(state.isError).toBe(true);
    expect((state.error as ApiRequestError).problem?.detail).toBe('Platform finance has already taken this request in.');
    expect(refresh).not.toHaveBeenCalled();
    expect(close).not.toHaveBeenCalled();
  });

  it('reads the list again when the sheet is closed after a refusal, and not otherwise', async () => {
    const refresh = vi.fn(async () => undefined);
    const reset = vi.fn();
    const close = vi.fn();
    await closeWithdraw({ failed: true, reset, close, refresh });
    expect(reset).toHaveBeenCalledOnce();
    expect(close).toHaveBeenCalledOnce();
    expect(refresh).toHaveBeenCalledOnce();
    await closeWithdraw({ failed: false, reset, close, refresh });
    expect(refresh).toHaveBeenCalledOnce();
  });

  it('closes the sheet and reads the list again after a success', async () => {
    const refresh = vi.fn(async () => undefined);
    const close = vi.fn();
    const observer = new MutationObserver(new QueryClient(), withdrawOptions(async () => ({ status: 'WITHDRAWN' }), { close, refresh }));
    await observer.mutate(undefined);
    expect(close).toHaveBeenCalledOnce();
    expect(refresh).toHaveBeenCalledOnce();
  });

  it('is dropped at once, never retried and never paused offline', () => {
    const options = withdrawOptions(async () => undefined, { close: () => undefined, refresh: async () => undefined });
    expect([options.gcTime, options.retry, options.networkMode]).toEqual([0, false, 'always']);
  });

  it('is wired that way in the list: no refresh on error, "withdrawn" said only after a success, the sheet closes through closeWithdraw', () => {
    const source = readFileSync(join(__dirname, '..', '..', 'components', 'payouts', 'requests-card.tsx'), 'utf8');
    expect(source).not.toMatch(/onError:/);
    expect(source).toContain('withdrawOptions(');
    expect(source.match(/closeWithdraw\(/g)).toHaveLength(2);
    // the announcement belongs to the success path only (the wrapped refresh), never to the one used after a refusal
    expect(source).toMatch(/refresh: async \(\) => \{\s*onSettled\(\);\s*await refresh\(\);/);
    expect(source).toMatch(/closeWithdraw\(\{ failed: withdraw\.isError, reset: withdraw\.reset, close: \(\) => setOpen\(false\), refresh \}\)/);
  });
});
