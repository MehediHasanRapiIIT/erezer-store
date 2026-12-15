-- "We've received your order": the email a customer gets when they place an order (the SMS still goes too).
-- On by default; Settings → Customer emails can turn it off if the mailbox's daily limit is near.
ALTER TABLE customer_email_settings ADD COLUMN order_placed_enabled BOOLEAN NOT NULL DEFAULT TRUE;
