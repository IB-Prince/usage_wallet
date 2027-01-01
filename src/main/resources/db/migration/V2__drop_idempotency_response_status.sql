-- Only successful responses are stored, and each endpoint has one success status.
ALTER TABLE idempotency_record DROP COLUMN response_status;
