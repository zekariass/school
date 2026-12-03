-- M22b · the first real payment provider adapters, Chapa and ArifPay (Database_Design §4.26 "As built (M22b)", §4.36; spec §61;
-- D30, D42). Owner decision of 2 December 2026: a country's payments are configurable between providers, chosen by DATA.
--
-- What this migration switches on: nothing.
--   * payment_providers gets the two provider rows (an adapter bean with the same code exists only when its
--     school.payments.providers.<code>.enabled is true and its credentials are configured);
--   * no row of country_payment_providers is added: an operator enables a provider for a country after the commercial agreement
--     (docs/ops/Runbook.md, "Switch a payment provider on for a country"); the enabled row with the lowest sort_order is the
--     country's default, so switching a country between providers is a data change;
--   * payment_provider_methods links the methods of a country (payment_methods, §4.36) to the provider that collects them, like
--     verification_provider_methods does for the verification service. It is created empty: the hosted checkout pages of both
--     providers offer the methods of the merchant account themselves (our code never names one), the list depends on each
--     commercial agreement, and payment_methods.code is a global key that M31c also seeds, so no method is seeded here.

insert into payment_providers (code, name, provider_type)
values ('CHAPA', 'Chapa', 'AGGREGATOR'),
       ('ARIFPAY', 'ArifPay', 'AGGREGATOR');

create table payment_provider_methods (          -- which methods (banks, wallets, cards) a provider collects; the country follows the method's
  provider_code   text not null references payment_providers,
  method_code     text not null references payment_methods,
  is_enabled      boolean not null default false, -- off until the operator confirms the method on the merchant account
  sort_order      smallint not null default 0,
  primary key (provider_code, method_code)
);
create index ix_payment_provider_methods_method on payment_provider_methods (method_code);
