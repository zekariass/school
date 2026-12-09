/**
 * Subscription plans, entitlements and the manual school subscription of P1
 * (Database_Design §4.20), and since M27 part B the platform's <b>price list</b> (versioned per plan and country, edited only by platform
 * administrators through {@code /platform/billing/plans}) and the tutor's side of the subscription rows. Other modules use
 * {@link com.nemaz.school.subscriptions.SubscriptionService} (schools), {@link com.nemaz.school.subscriptions.PlanPricing} (what a plan
 * costs in a country now) and {@link com.nemaz.school.subscriptions.TutorSubscriptions} (the rows of a tutor's listing runs).
 * This module depends on no payment or tenancy code (tenancy depends on it).
 */
@ApplicationModule(displayName = "Subscriptions")
package com.nemaz.school.subscriptions;

import org.springframework.modulith.ApplicationModule;
