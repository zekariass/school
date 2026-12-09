/**
 * Eight characters of an id, to tell rows apart where the API sends ids only. The last ones: ids are UUIDv7, whose first
 * characters are the time of creation, so everything made within a minute (a whole imported class) starts the same.
 */
export function shortId(id: string): string {
  return id.slice(-8);
}
