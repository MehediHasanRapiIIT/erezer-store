-- Erezer Invoice → shop: order statuses changed there come back here.

-- Where the shop got to in Erezer Invoice's list of status changes (one row).
CREATE TABLE invoice_app_sync (
    id          SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    -- Off: statuses don't come back, and staff change them here as before. Null counts as on.
    enabled     BOOLEAN,
    -- The last status change taken from Erezer Invoice (its id there).
    last_change BIGINT NOT NULL DEFAULT 0,
    checked_at  TIMESTAMPTZ,
    -- Why the last check failed (it can't be reached, the key was refused…); null when it worked.
    last_error  VARCHAR(500)
);
INSERT INTO invoice_app_sync (id) VALUES (1);

-- Per sent order: its status in Erezer Invoice, and a customer cancellation still to pass on.
ALTER TABLE order_invoice_send ADD COLUMN invoice_status VARCHAR(30);
ALTER TABLE order_invoice_send ADD COLUMN invoice_status_at TIMESTAMPTZ;
ALTER TABLE order_invoice_send ADD COLUMN cancel_pending BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE order_invoice_send ADD COLUMN cancel_reason VARCHAR(500);
-- Set when the customer cancelled here but Erezer Invoice had already shipped it.
ALTER TABLE order_invoice_send ADD COLUMN cancel_problem VARCHAR(500);
