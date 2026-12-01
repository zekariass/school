import { describe, expect, it } from 'vitest';

import { asciiToBytes, bytesToAscii } from './token-bytes';

describe('the bytes of a sealed token and its additional data', () => {
  it('round-trips a URL-safe token and an operation id', () => {
    for (const text of ['Zm9vYmFyYmF6cXV4MTIzNA', '00000000-0000-4000-8000-000000000001', 'a-b_c']) {
      expect(bytesToAscii(asciiToBytes(text))).toBe(text);
    }
    expect([...asciiToBytes('AZaz09-_')]).toEqual([65, 90, 97, 122, 48, 57, 45, 95]);
  });

  it('refuses anything that is not plain ASCII rather than guessing at it', () => {
    expect(() => asciiToBytes('tökén')).toThrow();
    expect(() => asciiToBytes('አማርኛ')).toThrow();
    expect(() => bytesToAscii(new Uint8Array([65, 200]))).toThrow();
  });
});
