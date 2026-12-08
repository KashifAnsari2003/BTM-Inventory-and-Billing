-- Backend migration: medicine expiry becomes month/year only.
--
-- App version 13 stores expiryDate as YYYY-MM. Run this once in Supabase after
-- shipping the app update so existing catalog and overlay rows use the same key.
-- Subscription plan_expiry_date is intentionally untouched.

-- 1. Remove duplicate overlay rows that collapse to the same month.
WITH normalized AS (
    SELECT
        ctid,
        row_number() OVER (
            PARTITION BY store_id, catalog_id, batch_number, left(expiry_date, 7)
            ORDER BY updated_at DESC, ctid DESC
        ) AS rn
    FROM public.store_stock
    WHERE expiry_date LIKE '____-__-%'
)
DELETE FROM public.store_stock s
USING normalized n
WHERE s.ctid = n.ctid AND n.rn > 1;

-- 2. Drop the artificial day from legacy YYYY-MM-DD expiry values.
UPDATE public.catalog_items
SET expiry_date = left(expiry_date, 7)
WHERE expiry_date LIKE '____-__-%';

UPDATE public.store_stock
SET expiry_date = left(expiry_date, 7)
WHERE expiry_date LIKE '____-__-%';

-- 3. Lock the new format for future writes.
ALTER TABLE public.catalog_items
    ALTER COLUMN expiry_date SET DEFAULT '2099-12';

ALTER TABLE public.catalog_items
    DROP CONSTRAINT IF EXISTS catalog_items_expiry_month_ck;
ALTER TABLE public.catalog_items
    ADD CONSTRAINT catalog_items_expiry_month_ck
    CHECK (expiry_date ~ '^[0-9]{4}-[0-9]{2}$');

ALTER TABLE public.store_stock
    DROP CONSTRAINT IF EXISTS store_stock_expiry_month_ck;
ALTER TABLE public.store_stock
    ADD CONSTRAINT store_stock_expiry_month_ck
    CHECK (expiry_date ~ '^[0-9]{4}-[0-9]{2}$');
