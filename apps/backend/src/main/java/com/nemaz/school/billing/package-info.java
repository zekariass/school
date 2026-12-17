/**
 * What the PLATFORM charges (Database_Design §4.26 {@code platform_invoices}): the listing subscription of a tutor today, the plan of
 * a school in M31. An invoice is issued at the price the platform's price list ({@code subscriptions.PlanPricing}) gives at that
 * moment and never changes afterwards (a database trigger refuses it); it is paid through the payment core (payable type
 * {@code PLATFORM_INVOICE}, the money goes to the platform's merchant account, never to a school); the payment's success reaches
 * the owner of the subscription through {@link com.nemaz.school.billing.PlatformInvoiceSubscriber}, in the same transaction that marks
 * the invoice paid. See the module README for the rules.
 */
@ApplicationModule(displayName = "Billing")
package com.nemaz.school.billing;

import org.springframework.modulith.ApplicationModule;
