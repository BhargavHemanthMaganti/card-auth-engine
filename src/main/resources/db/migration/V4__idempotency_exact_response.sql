-- jsonb re-orders object keys, so a replayed response came back with its fields
-- in a different order. json keeps the exact text, so a retry gets back the same body.
ALTER TABLE idempotency_keys
  ALTER COLUMN response_body TYPE json USING response_body::json;
