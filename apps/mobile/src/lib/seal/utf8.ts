/**
 * UTF-8 text to bytes and back, for the data sealed on the disk (names in Amharic or any other script). Written out here
 * because Hermes may lack `TextDecoder`. Decoding is strict: a malformed sequence, an overlong form, a surrogate or a value
 * past U+10FFFF throws, so damaged plaintext is refused rather than shown with replacement characters.
 */

export function utf8ToBytes(text: string): Uint8Array {
  const out: number[] = [];
  for (let i = 0; i < text.length; i++) {
    let code = text.charCodeAt(i);
    if (code >= 0xd800 && code <= 0xdbff) {
      const next = text.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        code = 0x10000 + ((code - 0xd800) << 10) + (next - 0xdc00);
        i++;
      } else {
        throw new Error('lone surrogate');
      }
    } else if (code >= 0xdc00 && code <= 0xdfff) {
      throw new Error('lone surrogate');
    }
    if (code < 0x80) out.push(code);
    else if (code < 0x800) out.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    else if (code < 0x10000) out.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    else out.push(0xf0 | (code >> 18), 0x80 | ((code >> 12) & 0x3f), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
  }
  return Uint8Array.from(out);
}

function continuation(bytes: Uint8Array, index: number): number {
  const byte = bytes[index];
  if (byte === undefined || (byte & 0xc0) !== 0x80) throw new Error('not UTF-8');
  return byte & 0x3f;
}

export function bytesToUtf8(bytes: Uint8Array): string {
  let text = '';
  let i = 0;
  while (i < bytes.length) {
    const first = bytes[i]!;
    let code: number;
    if (first < 0x80) {
      code = first;
      i += 1;
    } else if (first >= 0xc2 && first <= 0xdf) {
      code = ((first & 0x1f) << 6) | continuation(bytes, i + 1);
      i += 2;
    } else if (first >= 0xe0 && first <= 0xef) {
      code = ((first & 0x0f) << 12) | (continuation(bytes, i + 1) << 6) | continuation(bytes, i + 2);
      if (code < 0x800 || (code >= 0xd800 && code <= 0xdfff)) throw new Error('not UTF-8');
      i += 3;
    } else if (first >= 0xf0 && first <= 0xf4) {
      code = ((first & 0x07) << 18) | (continuation(bytes, i + 1) << 12) | (continuation(bytes, i + 2) << 6) | continuation(bytes, i + 3);
      if (code < 0x10000 || code > 0x10ffff) throw new Error('not UTF-8');
      i += 4;
    } else {
      throw new Error('not UTF-8');
    }
    text += String.fromCodePoint(code);
  }
  return text;
}
