-- V6__stand_in_processing.sql
-- Stand-in processing: when our engine is down, the card network decides swipes
-- itself with simple backup rules and tells us afterwards ("advice"). We must
-- honour those approvals even if we'd have declined, so we record:
--   who decided, what our engine would have said, and how much money we had to
--   front because the company didn't have it.

-- The network's own decline reason, for swipes it declined while we were down
ALTER TABLE authorizations DROP CONSTRAINT authorizations_decline_reason_check;
ALTER TABLE authorizations ADD CONSTRAINT authorizations_decline_reason_check CHECK (decline_reason IN (
  'card_frozen',
  'card_closed',
  'currency_not_supported',
  'merchant_category_blocked',
  'over_transaction_limit',
  'over_monthly_limit',
  'insufficient_funds',
  'stand_in_declined'));

ALTER TABLE authorizations
  -- 'issuer' = our engine decided. 'network_stand_in' = the network decided while we were down.
  ADD COLUMN decided_by text NOT NULL DEFAULT 'issuer'
      CHECK (decided_by IN ('issuer', 'network_stand_in')),
  -- For stand-in swipes: would our engine have approved it, and if not, why?
  ADD COLUMN engine_would_approve boolean,
  ADD COLUMN engine_decline_reason text CHECK (engine_decline_reason IN (
      'card_frozen', 'card_closed', 'currency_not_supported', 'merchant_category_blocked',
      'over_transaction_limit', 'over_monthly_limit', 'insufficient_funds')),
  -- Part of the hold the company couldn't cover, fronted from the exposure account.
  -- Given back to exposure first if the hold is released.
  ADD COLUMN uncovered_minor bigint NOT NULL DEFAULT 0 CHECK (uncovered_minor >= 0),
  ADD CONSTRAINT uncovered_within_held CHECK (uncovered_minor <= held_minor),
  ADD CONSTRAINT stand_in_has_verdict CHECK (
    decided_by = 'issuer' OR engine_would_approve IS NOT NULL);

-- System account for fronted money. Goes negative by design: its balance is
-- how much the issuer has paid out on behalf of companies that were short.
INSERT INTO accounts (id, company_id, kind, allow_negative)
VALUES ('a0000000-0000-0000-0000-000000000003', NULL, 'stand_in_exposure', true);
