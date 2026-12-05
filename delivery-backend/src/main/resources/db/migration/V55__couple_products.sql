-- Couple products (his & her): one line holds his piece (variant_id) and her piece (partner_variant_id).
-- A couple product is one with the built-in option "For: Him / Her" (id "couple"), so its stock is kept per
-- his size and per her size like any other option.
ALTER TABLE order_item ADD COLUMN partner_variant_id BIGINT;
ALTER TABLE cart ADD COLUMN partner_variant_id BIGINT;
