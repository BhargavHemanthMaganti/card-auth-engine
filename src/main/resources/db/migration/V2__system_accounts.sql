-- V2__system_accounts.sql
-- The two system accounts every environment needs, with fixed IDs so the
-- demo data, simulator and load test can refer to them.
-- They may go negative: the funding source "pays out" every top-up.

INSERT INTO accounts (id, company_id, kind, allow_negative) VALUES
  ('a0000000-0000-0000-0000-000000000001', NULL, 'funding_source',     true),
  ('a0000000-0000-0000-0000-000000000002', NULL, 'network_settlement', true);
