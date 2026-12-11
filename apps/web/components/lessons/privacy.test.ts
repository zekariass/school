import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over individual online lessons (M46w): a child's first name, the tutor a family chose, what a family wrote in a
 * dispute and above all the classroom's seat token stay in memory and nowhere else. The classroom's token comes from one call,
 * lives in one component's state, is handed to the provider's kit once and is never in an address, in storage, in a query or in
 * a log. The address of every page holds only ids, an instant, a length and the word `watch`. Source checks: a change that
 * adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const APP = join(WEB, "app", "[locale]");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const PAGES = [
  join(APP, "(app)", "tutoring", "lessons", "page.tsx"),
  join(APP, "(app)", "tutoring", "lessons", "[bookingId]", "page.tsx"),
  join(APP, "(app)", "tutoring", "book", "[tutorId]", "[serviceId]", "page.tsx"),
  join(APP, "(app)", "tutoring", "classroom", "[bookingId]", "page.tsx"),
  join(APP, "(platform)", "platform", "tutoring", "bookings", "page.tsx"),
  join(APP, "(platform)", "platform", "tutoring", "bookings", "[bookingId]", "page.tsx"),
  join(APP, "(platform)", "platform", "tutoring", "refunds", "page.tsx"),
];
const CONSOLE = ["lessons-bookings-view.tsx", "lessons-booking-detail.tsx", "lessons-refunds-view.tsx"].map((file) => join(WEB, "components", "console", file));
const SCREENS = [...list(join(WEB, "components", "lessons"), /\.tsx?$/), ...list(join(WEB, "lib", "lessons"), /\.ts$/), ...CONSOLE];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);
const file = (...parts: string[]) => join(WEB, ...parts);

// The room's one reading of the browser's storage is the removal of the kit's own keys (see "the classroom's hardening").
const NOT_THE_ROOM = (paths: string[]) => paths.filter((path) => !path.endsWith("realtime-room.tsx"));

describe("what the lesson screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the page's own address beyond a push of one of the fixed paths", /useSearchParams|window\.history|location\.(search|hash|replace)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
    ["offer a way around the platform", /mailto:|tel:/],
  ])("does not %s", (what, pattern) => {
    for (const path of what === "use browser storage" ? NOT_THE_ROOM(SCREENS) : SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("leaves for the payment provider through the one checkout link and nowhere else", () => {
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/window\.location\.(assign|href)[^;]*;/g)) {
        expect(path.endsWith("pay-panel.tsx") && /next\.url/.test(match[0]), name(path)).toBe(true);
      }
    }
  });

  it("puts only ids, an instant, a length and the word watch in an address", () => {
    const rules = read(file("lib", "lessons", "rules.ts"));
    expect(rules).toMatch(/\?start=\$\{encodeURIComponent\(link\.startsAt\)\}&minutes=\$\{link\.durationMinutes\}/);
    expect(rules).toContain("export const lessonHref = (bookingId: string) => `/tutoring/lessons/${bookingId}`;");
    expect(rules).toContain("export const classroomHref = (bookingId: string) => `/tutoring/classroom/${bookingId}`;");
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) {
        expect(match[1], name(path)).toMatch(/^(\/tutor-directory\/\$\{[A-Za-z.]*[iI]d\}|\/platform\/tutoring\/bookings\/\$\{[A-Za-z.]*[iI]d\}|\$\{classroomHref\(id\)\}\?watch=1)$/);
      }
      for (const match of source.matchAll(/router\.push\(([^)]*)\)/g)) expect(match[1], name(path)).toMatch(/^(lessonHref\(|bookingHref\(|PAYMENT_RETURN_PATH|host \?)/);
    }
  });

  it("gives every page a fixed title and reads its ids only inside Suspense", () => {
    for (const path of PAGES) {
      const source = read(path);
      expect(source, name(path)).toMatch(/export async function generateMetadata\(\)/);
      if (/\[(bookingId|tutorId|serviceId)\]/.test(path)) expect(source, name(path)).toMatch(/isUuid|parseBookingLink/);
    }
  });

  it("gives every query a short life, never repeats a counted read by itself and drops every mutation at once", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const match of source.matchAll(/use(?:Infinite)?Query\(\{[\s\S]*?\}\)(?=;|\.)/g)) {
        expect(match[0], name(path)).toMatch(/gcTime: (LESSONS|OPS|LEARNERS|TUTORING|DIRECTORY|0)|\.\.\.COUNTED_READ/);
        expect(match[0], name(path)).toMatch(/retry: false|\.\.\.COUNTED_READ/);
      }
      for (const match of source.matchAll(/useMutation\(\{[\s\S]*?\n\s*\}\)/g)) expect(match[0], name(path)).toMatch(/gcTime: 0/);
      for (const match of source.matchAll(/useMutation\(\{[^\n]*\}\)/g)) expect(match[0], name(path)).toMatch(/gcTime: 0/);
    }
    const queries = read(file("lib", "lessons", "queries.ts"));
    expect(queries).toMatch(/LESSONS_GC_MS = 3 \* 60_000/);
    expect(queries).toMatch(/OPS_GC_MS = 60_000/);
  });

  it("keeps names, drafts and texts out of every query key (ids, scopes, filters and cursors only)", () => {
    const keys = read(file("lib", "lessons", "queries.ts"));
    const body = keys.slice(keys.indexOf("export const lk"), keys.indexOf("const api"));
    expect(body).not.toMatch(/name|draft|text|note|title|reason|token/i);
  });
});

describe("the classroom's token", () => {
  const classroom = read(file("components", "lessons", "classroom-view.tsx"));

  it("is asked for in one place, by a mutation that is dropped at once, and copied into component state", () => {
    const calls = SCREENS.filter((path) => /joinLesson\(/.test(read(path)) && !path.endsWith("queries.ts"));
    expect(calls.map(name)).toEqual([name(file("components", "lessons", "classroom-view.tsx"))]);
    expect(classroom).toMatch(/useMutation\(\{\s*gcTime: 0,\s*mutationFn: \(\) => \(group \? joinGroupSession\(bookingId, watch\) : joinLesson\(bookingId, watch\)\)/);
    expect(classroom).toMatch(/useState<JoinTicket \| null>\(null\)/);
    expect(classroom).toMatch(/if \(isSuccess\) reset\(\)/);
    // The join is never a query: nothing can refetch, cache or persist the seat.
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(/useQuery\([^)]*joinLesson|queryFn: \(\) => joinLesson/);
  });

  it("is handed to the provider's kit once and read nowhere else", () => {
    for (const path of SCREENS) {
      const source = read(path);
      const uses = [...source.matchAll(/\.token\b/g)].length;
      if (path.endsWith("classroom-view.tsx")) expect(uses, name(path)).toBe(2);
      else expect(uses, name(path)).toBe(0);
    }
    expect(classroom).toContain("authToken={ticket.token}");
    const room = read(file("components", "lessons", "realtime-room.tsx"));
    expect(room.match(/authToken/g)!.length).toBe(3);
    expect(room).not.toMatch(/setItem|getItem|sessionStorage|console\./);
    // Nothing is switched on before the person chooses it, and no Google font is requested.
    expect(room).toContain("defaults: { audio: false, video: false }");
    expect(room).not.toMatch(/googleFont/);
    // The placeholder room never shows it.
    expect(read(file("components", "lessons", "simulated-room.tsx"))).not.toMatch(/token/i);
  });

  it("is never put in a query key, a mutation key, a link or a message", () => {
    expect(classroom).not.toMatch(/queryKey:[^\n]*token|mutationKey|href=\{[^}]*token|router\.push\([^)]*token/);
    expect(read(file("lib", "lessons", "queries.ts"))).not.toMatch(/token/i);
  });

  it("is loaded only in the browser, on the classroom page", () => {
    expect(classroom).toMatch(/dynamic\(\(\) => import\("\.\/realtime-room"\), \{\s*ssr: false/);
    for (const path of SCREENS) {
      if (path.endsWith("realtime-room.tsx")) continue;
      expect(read(path), name(path)).not.toMatch(/@cloudflare\/realtimekit/);
    }
  });
});

describe("what a lesson's money screens claim", () => {
  it("never says a payment worked from having been sent back: the return page asks the server", () => {
    const pay = read(file("components", "lessons", "pay-panel.tsx"));
    expect(pay).toMatch(/payableType: "TUTORING_BOOKING"/);
    expect(pay).toMatch(/rememberPayment\(\{ paymentId: payment\.id, invoiceId: bookingId, kind: "lesson" \}\)/);
    expect(pay).not.toMatch(/succeeded|confirmPayment/);
    // The family never sends an amount: only the booking's id.
    expect(pay).not.toMatch(/amountMinor:|priceMinor:/);
  });

  it("does not store a payment anywhere but the one tab-scoped memory of the payment screens", () => {
    for (const path of NOT_THE_ROOM(SCREENS)) expect(read(path), name(path)).not.toMatch(/sessionStorage|localStorage/);
  });
});

describe("the classroom's hardening", () => {
  const room = read(file("components", "lessons", "realtime-room.tsx"));
  const view = read(file("components", "lessons", "classroom-view.tsx"));
  const config = read(file("lib", "lessons", "classroom-config.ts"));

  it("keeps only the participant of the join answer's hostRef in a group seat, and silences the rest locally", () => {
    expect(view).toContain("hostRef={ticket.hostRef}");
    expect(room).toMatch(/hostOnlyMeeting\(meeting as never, hostRef\)/);
    expect(room).toMatch(/silenceOthers\(meeting as unknown as SilenceableMeeting, hostRef\)/);
    // The host is never guessed from a preset name.
    expect(config).not.toMatch(/presetName|NON_HOST_PRESET/);
  });

  it("gives the kit a config without messaging and without a Google font, and keeps it from loading the preset's own", () => {
    expect(room).toMatch(/restrictClassroomConfig\(createDefaultConfig\(\)\)/);
    expect(room).toMatch(/config=\{config\} loadConfigFromPreset=\{false\}/);
    expect(room).toContain("overrides={CLASSROOM_OVERRIDES}");
    expect(room).not.toMatch(/googleFont/);
    // Whatever font link still appears is removed, as it appears.
    expect(room).toMatch(/new MutationObserver\(\(\) => removeGoogleFontLinks\(document\)\)/);
    expect(room).toMatch(/observer\.observe\(document\.head, \{ childList: true \}\)/);
    // The config module itself never names a font host except to refuse it.
    expect(config.match(/fonts\.g/g)!.length).toBe(2);
  });

  it("reads the browser's storage only to remove the kit's own keys", () => {
    expect(room.match(/localStorage/g)).toHaveLength(1);
    expect(room).toContain("return window.localStorage;");
    expect(room).toMatch(/clearKitStorage\(kitStorage\(\)\)/);
    expect(config).not.toMatch(/setItem|getItem|\.clear\(\)/);
  });

  it("leaves the meeting on every way out: the Leave button, the kit's own leave, unmount and the page being hidden", () => {
    expect(room).toContain("leaveOnUnmount");
    expect(room).toMatch(/bindLeave\(meeting, \{/);
    expect(room).toMatch(/window\.addEventListener\("pagehide", listener\)/);
    expect(room).toMatch(/registerLeave\(bound\.leave\)/);
    expect(room).toMatch(/bound\.dispose\(\)/);
    expect(room).toMatch(/meeting\.self\.on\("roomLeft", left\)/);
    // The Leave button ends the meeting before the token is dropped and the page is replaced.
    expect(view).toMatch(/leaveRoom\.current\?\.\(\);\s*onLeave\(\);\s*load\(/);
  });

  it("drops the seat and says so when the room cannot be opened, without reading or logging what the SDK says", () => {
    expect(room).toMatch(/initMeeting\([^)]*\)\)?\.catch\(\(\) => failed\.current\(\)\)/);
    expect(view).toMatch(/setTicket\(null\);\s*setRoomFailed\(true\)/);
    expect(view).toContain('data-testid="room-failed"');
    expect(room).not.toMatch(/catch \(\w+\)|\.catch\(\(\w+\)/);
  });

  it("does not offer a second hold once one was made", () => {
    expect(read(file("components", "lessons", "confirm-view.tsx"))).toMatch(/!hold\.isSuccess/);
  });
});
