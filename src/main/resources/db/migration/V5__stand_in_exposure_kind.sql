-- V5__stand_in_exposure_kind.sql
-- A new system account kind for money the issuer had to front during an outage.
-- (Kept alone in its own migration: Postgres won't let a new enum value be used
-- in the same transaction that adds it. V6 uses it.)

ALTER TYPE account_kind ADD VALUE IF NOT EXISTS 'stand_in_exposure';
