-- V3__authorization_response.sql
-- Store the company's available balance right after each decision, so a
-- duplicate swipe gets back exactly the same response body as the original.

ALTER TABLE authorizations ADD COLUMN available_after_minor bigint;

-- The dashboard lists recent swipes across all cards, newest first.
CREATE INDEX authorizations_created_idx ON authorizations (created_at DESC);
