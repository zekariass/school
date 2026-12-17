import type { components } from '@school/api-client';

type S = components['schemas'];

export type ChildBalance = S['ChildBalanceView'];
export type InvoiceSummary = S['GuardianInvoiceSummary'];
export type InvoicePage = S['CursorPageGuardianInvoiceSummary'];
export type Invoice = S['GuardianInvoiceView'];
export type InvoiceStatus = Invoice['status'];
export type Installment = S['InstallmentView'];
export type InvoiceLine = S['InvoiceLineView'];
export type Receipt = S['GuardianReceiptView'];
export type ReceiptPage = S['CursorPageGuardianReceiptView'];
export type ReceiptLine = S['FeeReceiptLine'];
export type ReceiptMethod = Receipt['method'];
export type Credit = S['GuardianFeeCreditView'];
export type CreditEntry = S['GuardianFeeCreditEntry'];
export type Payment = S['PaymentView'];
/** A payment without its checkout link: the link is never kept ("never stored by clients"). */
export type PaymentStatusView = Omit<Payment, 'checkoutUrl'>;
