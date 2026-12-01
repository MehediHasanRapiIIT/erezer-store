-- "Start from now": the first check after statuses are switched on (or back on) only notes each sent order's
-- current status in Erezer Invoice; it moves no order and sends no email. Later checks apply new changes.
ALTER TABLE invoice_app_sync ADD COLUMN started BOOLEAN NOT NULL DEFAULT FALSE;
