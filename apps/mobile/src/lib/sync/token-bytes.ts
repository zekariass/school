/**
 * Plain-ASCII text to bytes and back, for the sealed card token. A token and an operation id are URL-safe ASCII, so no
 * `TextEncoder`/`TextDecoder` is needed (Hermes may lack the decoder); anything else is refused rather than guessed at.
 */

export function asciiToBytes(text: string): Uint8Array {
  const bytes = new Uint8Array(text.length);
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code > 0x7f) throw new Error('not ASCII');
    bytes[i] = code;
  }
  return bytes;
}

export function bytesToAscii(bytes: Uint8Array): string {
  let text = '';
  for (const byte of bytes) {
    if (byte > 0x7f) throw new Error('not ASCII');
    text += String.fromCharCode(byte);
  }
  return text;
}
