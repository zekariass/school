import { MutationObserver, QueryClient } from "@tanstack/react-query";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { closeWithdraw, withdrawOptions } from "./withdraw";

const refusal = () => new ApiRequestError(409, { type: "about:blank", title: "x", detail: "Platform finance has already taken this request in.", status: 409 } as never);

describe("withdrawing a request", () => {
  it("keeps a refusal readable: the list is not read again while the dialog shows it", async () => {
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
    expect((state.error as ApiRequestError).problem?.detail).toBe("Platform finance has already taken this request in.");
    expect(refresh).not.toHaveBeenCalled();
    expect(close).not.toHaveBeenCalled();
  });

  it("reads the list again when the dialog is closed after a refusal, and not otherwise", async () => {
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

  it("closes the dialog and reads the list again after a success", async () => {
    const refresh = vi.fn(async () => undefined);
    const close = vi.fn();
    const observer = new MutationObserver(new QueryClient(), withdrawOptions(async () => ({ status: "WITHDRAWN" }), { close, refresh }));
    await observer.mutate(undefined);
    expect(close).toHaveBeenCalledOnce();
    expect(refresh).toHaveBeenCalledOnce();
  });

  it("is wired that way in the list: no refresh on error, focus goes to the row, the dialog closes through closeWithdraw", () => {
    const source = readFileSync(join(import.meta.dirname, "..", "..", "components", "payouts", "requests-card.tsx"), "utf8");
    expect(source).not.toMatch(/onError:/);
    expect(source).toContain("withdrawOptions(");
    expect(source).toContain("closeWithdraw(");
    expect(source).toContain("rowRef.current?.focus()");
    expect(source).toContain("tabIndex={-1}");
  });
});
