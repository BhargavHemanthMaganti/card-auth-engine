-- V1__init_schema.sql
-- Core schema for the card authorization engine.
-- Flyway runs this file in a single transaction when the app starts.
--
-- Big ideas (details in docs/decisions.md):
--   * Money is always an integer number of cents (bigint). Never floats.
--   * Every money movement is a ledger transaction whose entries sum to zero.
--   * The database itself refuses unbalanced transactions, overdrafts and
--     edits to history, so a bug in app code can't corrupt the books.


-- ---------------------------------------------------------------------------
-- Types
-- ---------------------------------------------------------------------------

CREATE TYPE account_kind AS ENUM (
  'company_available',   -- money the company can still spend
  'company_held',        -- money set aside for approved swipes not yet charged
  'funding_source',      -- system: where company top-ups come from
  'network_settlement'   -- system: where captured money goes (pays merchants)
);

CREATE TYPE card_status AS ENUM ('active', 'frozen', 'closed');

CREATE TYPE auth_status AS ENUM (
  'approved',            -- hold placed, waiting for the final charge
  'declined',
  'partially_captured',  -- some of the hold has been charged
  'captured',            -- fully charged, hold gone
  'reversed',            -- merchant cancelled before charging
  'expired'              -- never charged, hold dropped after N days
);

-- ---------------------------------------------------------------------------
-- Companies and ledger accounts
-- ---------------------------------------------------------------------------

CREATE TABLE companies (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name        text NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE accounts (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id      uuid REFERENCES companies(id),   -- NULL for system accounts
  kind            account_kind NOT NULL,
  currency        char(3) NOT NULL DEFAULT 'USD',
  -- Cached balance. Only the ledger trigger below should change it.
  balance_minor   bigint NOT NULL DEFAULT 0,
  allow_negative  boolean NOT NULL DEFAULT false,
  created_at      timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT no_overdraft CHECK (allow_negative OR balance_minor >= 0),
  CONSTRAINT company_accounts_have_company CHECK (
    (kind IN ('company_available', 'company_held')) = (company_id IS NOT NULL)
  ),
  -- NULLS NOT DISTINCT: also only one of each system account
  CONSTRAINT one_account_per_kind UNIQUE NULLS NOT DISTINCT (company_id, kind)
);

-- ---------------------------------------------------------------------------
-- Ledger (append-only, double-entry)
-- ---------------------------------------------------------------------------

CREATE TABLE ledger_transactions (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  kind          text NOT NULL CHECK (kind IN (
                  'funding', 'auth_hold', 'hold_release', 'capture', 'refund')),
  reference_id  uuid,          -- e.g. the authorization this belongs to
  description   text,
  created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ledger_entries (
  id              bigserial PRIMARY KEY,
  transaction_id  uuid NOT NULL REFERENCES ledger_transactions(id),
  account_id      uuid NOT NULL REFERENCES accounts(id),
  amount_minor    bigint NOT NULL CHECK (amount_minor <> 0),  -- + in, - out
  currency        char(3) NOT NULL,
  created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ledger_entries_account_idx ON ledger_entries (account_id, id);
CREATE INDEX ledger_entries_txn_idx ON ledger_entries (transaction_id);

-- Apply each entry to its account's cached balance.
-- The UPDATE takes a row lock on the account, so two swipes spending from the
-- same company wait in line instead of both spending the last $50.
-- If the new balance breaks no_overdraft, the whole transaction fails.
CREATE FUNCTION apply_ledger_entry() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  acct_currency char(3);
BEGIN
  SELECT currency INTO acct_currency FROM accounts WHERE id = NEW.account_id;
  IF acct_currency IS DISTINCT FROM NEW.currency THEN
    RAISE EXCEPTION 'currency mismatch: entry is %, account % is %',
      NEW.currency, NEW.account_id, acct_currency
      USING ERRCODE = 'check_violation';
  END IF;

  UPDATE accounts
     SET balance_minor = balance_minor + NEW.amount_minor
   WHERE id = NEW.account_id;

  RETURN NEW;
END $$;

CREATE TRIGGER ledger_entries_apply
  BEFORE INSERT ON ledger_entries
  FOR EACH ROW EXECUTE FUNCTION apply_ledger_entry();

-- At commit time, every ledger transaction must sum to exactly zero.
CREATE FUNCTION check_transaction_balanced() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  total bigint;
BEGIN
  SELECT sum(amount_minor) INTO total
    FROM ledger_entries WHERE transaction_id = NEW.transaction_id;
  IF total <> 0 THEN
    RAISE EXCEPTION 'ledger transaction % is unbalanced (sum = %)',
      NEW.transaction_id, total
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER ledger_entries_balanced
  AFTER INSERT ON ledger_entries
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION check_transaction_balanced();

-- History is never edited. Mistakes are fixed with a new, opposite transaction.
CREATE FUNCTION reject_ledger_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'ledger is append-only: % on % is not allowed',
    TG_OP, TG_TABLE_NAME
    USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER ledger_entries_append_only
  BEFORE UPDATE OR DELETE ON ledger_entries
  FOR EACH ROW EXECUTE FUNCTION reject_ledger_change();
CREATE TRIGGER ledger_entries_no_truncate
  BEFORE TRUNCATE ON ledger_entries
  FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_change();
CREATE TRIGGER ledger_transactions_append_only
  BEFORE UPDATE OR DELETE ON ledger_transactions
  FOR EACH ROW EXECUTE FUNCTION reject_ledger_change();
CREATE TRIGGER ledger_transactions_no_truncate
  BEFORE TRUNCATE ON ledger_transactions
  FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_change();

-- ---------------------------------------------------------------------------
-- Cards and spending rules
-- ---------------------------------------------------------------------------

CREATE TABLE cards (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id       uuid NOT NULL REFERENCES companies(id),
  cardholder_name  text NOT NULL,
  last4            char(4) NOT NULL CHECK (last4 ~ '^[0-9]{4}$'),
  status           card_status NOT NULL DEFAULT 'active',
  created_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX cards_company_idx ON cards (company_id);

-- One row of rules per card. NULL means "no rule of this type".
CREATE TABLE card_controls (
  card_id              uuid PRIMARY KEY REFERENCES cards(id),
  per_txn_limit_minor  bigint CHECK (per_txn_limit_minor > 0),
  monthly_limit_minor  bigint CHECK (monthly_limit_minor > 0),
  allowed_mccs         char(4)[],   -- if set, ONLY these merchant categories
  blocked_mccs         char(4)[],   -- always declined
  updated_at           timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- Authorizations (one row per swipe the network asks about)
-- ---------------------------------------------------------------------------

CREATE TABLE authorizations (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  -- The network's own ID for this swipe. UNIQUE = duplicate swipes can't
  -- create a second hold; the API returns the stored decision instead.
  network_auth_id   text NOT NULL UNIQUE,
  card_id           uuid NOT NULL REFERENCES cards(id),
  amount_minor      bigint NOT NULL CHECK (amount_minor > 0),
  currency          char(3) NOT NULL,
  merchant_name     text NOT NULL,
  mcc               char(4) NOT NULL,          -- merchant category code
  merchant_country  char(2),
  approved          boolean NOT NULL,
  status            auth_status NOT NULL,
  decline_reason    text CHECK (decline_reason IN (
                      'card_frozen',
                      'card_closed',
                      'currency_not_supported',
                      'merchant_category_blocked',
                      'over_transaction_limit',
                      'over_monthly_limit',
                      'insufficient_funds')),
  held_minor        bigint NOT NULL DEFAULT 0 CHECK (held_minor >= 0),
  captured_minor    bigint NOT NULL DEFAULT 0 CHECK (captured_minor >= 0),
  refunded_minor    bigint NOT NULL DEFAULT 0 CHECK (refunded_minor >= 0),
  -- Every rule that was checked and its result, for the "why?" view.
  rules_evaluated   jsonb NOT NULL DEFAULT '[]'::jsonb,
  decision_ms       numeric(8, 3),
  expires_at        timestamptz,
  created_at        timestamptz NOT NULL DEFAULT now(),
  updated_at        timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT decision_is_consistent CHECK (
    (approved AND decline_reason IS NULL AND status <> 'declined') OR
    (NOT approved AND decline_reason IS NOT NULL AND status = 'declined'
       AND held_minor = 0 AND captured_minor = 0)
  ),
  CONSTRAINT refund_not_more_than_captured CHECK (refunded_minor <= captured_minor)
);

CREATE INDEX authorizations_card_time_idx ON authorizations (card_id, created_at DESC);
CREATE INDEX authorizations_open_holds_idx ON authorizations (expires_at)
  WHERE status IN ('approved', 'partially_captured');

-- Final charges ("clearing") and refunds from the network.
CREATE TABLE captures (
  id                     uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  authorization_id       uuid NOT NULL REFERENCES authorizations(id),
  network_capture_id     text NOT NULL UNIQUE,
  amount_minor           bigint NOT NULL CHECK (amount_minor > 0),
  ledger_transaction_id  uuid NOT NULL REFERENCES ledger_transactions(id),
  created_at             timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE refunds (
  id                     uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  authorization_id       uuid NOT NULL REFERENCES authorizations(id),
  network_refund_id      text NOT NULL UNIQUE,
  amount_minor           bigint NOT NULL CHECK (amount_minor > 0),
  ledger_transaction_id  uuid NOT NULL REFERENCES ledger_transactions(id),
  created_at             timestamptz NOT NULL DEFAULT now()
);

-- Idempotency for your own API (e.g. POST /companies/{id}/fund).
-- Client sends an Idempotency-Key header; a retry gets the saved response.
CREATE TABLE idempotency_keys (
  key              text PRIMARY KEY,
  request_hash     text NOT NULL,   -- same key + different body = 422
  response_status  int,
  response_body    jsonb,
  created_at       timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- Handy views
-- ---------------------------------------------------------------------------

-- How much each card has used this calendar month (UTC).
-- Counts open holds + captured amounts. Refunds don't give limit back.
CREATE VIEW card_spend_this_month AS
SELECT c.id AS card_id,
       COALESCE(sum(a.held_minor + a.captured_minor), 0)::bigint AS spent_minor
  FROM cards c
  LEFT JOIN authorizations a
         ON a.card_id = c.id
        AND a.approved
        AND a.created_at >= date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC'
 GROUP BY c.id;

-- Company balances in one place, for the dashboard.
CREATE VIEW company_balances AS
SELECT co.id AS company_id,
       co.name,
       av.balance_minor AS available_minor,
       hd.balance_minor AS held_minor,
       av.currency
  FROM companies co
  JOIN accounts av ON av.company_id = co.id AND av.kind = 'company_available'
  JOIN accounts hd ON hd.company_id = co.id AND hd.kind = 'company_held';

