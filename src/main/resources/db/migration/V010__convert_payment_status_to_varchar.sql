-- V010__convert_payment_status_to_varchar.sql
-- payments.status was a native Postgres enum (payment_status) specifically so the database
-- rejects invalid statuses outright. That held up fine under JPA/Hibernate (NAMED_ENUM), but
-- Spring Data R2DBC pre-declares each bind parameter's wire type independently of any driver-
-- level codec registration - registering an EnumCodec (even at FIRST priority) never gets
-- consulted for that declaration, so every insert/update failed with "column status is of type
-- payment_status but expression is of type character varying". Verified against a live
-- Testcontainers Postgres instance before making this change - this isn't a config tweak, it's a
-- documented interoperability gap between Spring Data R2DBC's SQL generation and native Postgres
-- enum columns.
--
-- Switching to VARCHAR with an explicit CHECK constraint keeps the same guarantee (invalid
-- statuses are still rejected at the database level, not just trusted to application code) using
-- a column type R2DBC's automatic SQL generation already handles correctly by default.
--
-- payment_audit_log (not yet used by any application code) still uses the payment_status enum
-- type directly and is left untouched - only the payments table's own column is affected.

-- V003's two partial indexes embed their predicate literals cast to the old enum type
-- (status = 'FAILED'::payment_status), which ALTER COLUMN TYPE cannot rewrite in place - it
-- fails with "operator does not exist: character varying = payment_status" while trying to
-- rebuild them. Drop them first and recreate afterward; the predicates read identically against
-- the new VARCHAR column.
DROP INDEX idx_payments_active;
DROP INDEX idx_payments_recent_failures;

ALTER TABLE payments ALTER COLUMN status DROP DEFAULT;
ALTER TABLE payments ALTER COLUMN status TYPE VARCHAR(20) USING status::text;
ALTER TABLE payments ALTER COLUMN status SET DEFAULT 'PENDING';

ALTER TABLE payments
  ADD CONSTRAINT chk_payments_status
  CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED', 'REFUNDED', 'CANCELLED'));

CREATE INDEX idx_payments_active ON payments(user_id, status)
WHERE status IN ('PENDING', 'PROCESSING');

CREATE INDEX idx_payments_recent_failures ON payments(user_id, created_at DESC)
WHERE status = 'FAILED';
