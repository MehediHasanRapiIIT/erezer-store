-- Order changes both ways with Erezer Invoice, until the order is shipped.

-- The last staff edit taken from Erezer Invoice (its id there).
ALTER TABLE invoice_app_sync ADD COLUMN last_edit BIGINT NOT NULL DEFAULT 0;

-- A change made here that Erezer Invoice hasn't got yet (it couldn't be reached), and why a change didn't go through.
ALTER TABLE order_invoice_send ADD COLUMN edit_pending BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE order_invoice_send ADD COLUMN edit_problem VARCHAR(500);
