/**
 * School subscription billing (M31): what a school pays the PLATFORM for its plan, yearly, at a price that depends on its size (its
 * ACTIVE students, counted when an invoice is issued and copied onto it), less the volume discount of the size tiers and the school's
 * own discount. The price list is {@code subscriptions} ({@code PlanPricing.quoteForSchool}); the invoice and the payment are
 * {@code billing}'s ({@code PlatformInvoices}, payable {@code PLATFORM_INVOICE}, the platform's merchant account); this module owns what
 * paying buys ({@code SchoolInvoiceSubscriber}), the trial, the grace, the reminders and the per-school discounts. Ships off: the
 * setting {@code school_billing.enabled}. See the module README.
 */
@ApplicationModule(displayName = "School billing")
package com.nemaz.school.schoolbilling;

import org.springframework.modulith.ApplicationModule;
