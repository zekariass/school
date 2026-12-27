/**
 * Turning downloaded bytes into an inline image (`data:image/...;base64,...`). The system's print engine cannot open local files
 * or signed links reliably (iOS, `expo-print`: "printing from HTML does not support local asset URLs"), so every picture of a
 * certificate travels inside the document, in memory. Pure and tested: no React Native.
 */

const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

export function toBase64(bytes: Uint8Array): string {
  const parts: string[] = [];
  // Chunks of 3 bytes, joined in blocks so that a large picture does not build a huge intermediate array of one-character strings.
  const BLOCK = 3 * 4096;
  for (let start = 0; start < bytes.length; start += BLOCK) {
    let out = '';
    const end = Math.min(bytes.length, start + BLOCK);
    for (let i = start; i < end; i += 3) {
      const a = bytes[i]!;
      const b = i + 1 < bytes.length ? bytes[i + 1]! : 0;
      const c = i + 2 < bytes.length ? bytes[i + 2]! : 0;
      const n = (a << 16) | (b << 8) | c;
      out += ALPHABET[(n >> 18) & 63]! + ALPHABET[(n >> 12) & 63]!;
      out += i + 1 < bytes.length ? ALPHABET[(n >> 6) & 63]! : '=';
      out += i + 2 < bytes.length ? ALPHABET[n & 63]! : '=';
    }
    parts.push(out);
  }
  return parts.join('');
}

export type ImageMime = 'image/jpeg' | 'image/png' | 'image/webp';

/**
 * The type of an image from its first bytes, never from a header or a name: JPEG, PNG and WebP only (the school's art is
 * re-encoded by the API to JPEG). Anything else (an SVG, an HTML error page) is `null` and is left out of the certificate.
 */
export function sniffImage(bytes: Uint8Array): ImageMime | null {
  if (bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return 'image/jpeg';
  if (bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47 && bytes[4] === 0x0d && bytes[5] === 0x0a && bytes[6] === 0x1a && bytes[7] === 0x0a) {
    return 'image/png';
  }
  if (
    bytes.length >= 12 &&
    bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46 &&
    bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50
  ) {
    return 'image/webp';
  }
  return null;
}

/** An inline image for the printed document, or `null` when the bytes are not a picture this app prints. */
export function imageDataUri(bytes: Uint8Array): string | null {
  const mime = sniffImage(bytes);
  return mime ? `data:${mime};base64,${toBase64(bytes)}` : null;
}
