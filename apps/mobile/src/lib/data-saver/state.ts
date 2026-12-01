/**
 * The data saver choice, readable outside React (query options, timers, `refetchInterval` functions), like `getCurrentLocale`.
 * The preferences provider is the only writer.
 */
let current = false;

export function getDataSaver(): boolean {
  return current;
}

export function setDataSaver(value: boolean): void {
  current = value;
}
