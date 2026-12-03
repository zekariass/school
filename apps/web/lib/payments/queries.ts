import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { Payable, Payment } from "./checkout";

/** Query keys of the payer's own payments (memory only). */
export const pk = {
  status: (paymentId: string) => ["payments", "status", paymentId] as const,
  confirm: (paymentId: string) => ["payments", "confirm", paymentId] as const,
};

/** A payment without its checkout link: links are never kept ("never stored by clients"). */
export type PaymentStatusView = Omit<Payment, "checkoutUrl">;

function withoutLink({ checkoutUrl, ...rest }: Payment): PaymentStatusView {
  void checkoutUrl;
  return rest;
}

/** Starts (or resumes) paying one payable. The amount comes from the invoice, never from here. */
export async function startPayment(payable: Payable, idempotencyKey: string): Promise<Payment> {
  return unwrap(
    await getBrowserApi().POST("/api/v1/payments", {
      headers: { "Idempotency-Key": idempotencyKey },
      body: { payableType: payable.payableType, payableId: payable.payableId },
    }),
  );
}

/** The server asks the provider now. Rate limited per payer. */
export async function confirmPayment(paymentId: string): Promise<PaymentStatusView> {
  return withoutLink(
    unwrap(await getBrowserApi().POST("/api/v1/payments/{paymentId}/confirm", { params: { path: { paymentId } } })),
  );
}

/** The payment as stored (no provider call). */
export async function fetchPayment(paymentId: string): Promise<PaymentStatusView> {
  return withoutLink(unwrap(await getBrowserApi().GET("/api/v1/payments/{paymentId}", { params: { path: { paymentId } } })));
}
