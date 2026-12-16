-- V4__idempotency_exact_response.sql
-- jsonb re-orders object keys, so a replayed response came back with its fields
-- in a different order than the original. json keeps the exact text, so a retry
-- gets back byte-for-byte the same body.

ALTER TABLE idempotency_keys
  ALTER COLUMN response_body TYPE json USING response_body::json;
