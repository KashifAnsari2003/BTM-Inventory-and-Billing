-- BTM Pharmacy cloud schema v2 (phase 1 hybrid catalog)
--
-- Phase 1 intentionally uses app-level store_id filtering with the Supabase
-- anon key. Do NOT enable RLS yet: true per-store isolation needs Supabase Auth
-- and is planned for phase 2.
--
-- Run this in the Supabase SQL editor. It removes the old full-catalog mirror
-- tables and keeps merchants, company_catalog, sales and expense tables intact.

-- ---------------------------------------------------------------------------
-- 1. Remove legacy cloud catalog tables.
--    The immutable 3000-row catalog now ships inside the APK. Only the small
--    per-store stock overlay is synced from the app.
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS cloud_batches;
DROP TABLE IF EXISTS cloud_medicines;

-- ---------------------------------------------------------------------------
-- 2. Immutable master catalog.
--    Seed from app/src/main/assets/medicine_catalog.json using Supabase CLI or
--    an admin-side import. The app does not write to this table in phase 1.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS catalog_items (
    catalog_id              TEXT PRIMARY KEY,
    name                    TEXT NOT NULL,
    generic_name            TEXT NOT NULL DEFAULT '',
    company                 TEXT NOT NULL DEFAULT '',
    unit                    TEXT NOT NULL,
    category                TEXT NOT NULL DEFAULT 'Medicine',
    barcode                 TEXT NOT NULL,
    batch_number            TEXT NOT NULL DEFAULT 'CATALOG',
    expiry_date             TEXT NOT NULL DEFAULT '2099-12',
    purchase_price          NUMERIC(12, 2) NOT NULL DEFAULT 0,
    mrp                     NUMERIC(12, 2) NOT NULL DEFAULT 0,
    stock_quantity          INTEGER NOT NULL DEFAULT 0 CHECK (stock_quantity = 0),
    stock_quantity_unit     TEXT NOT NULL DEFAULT 'pills' CHECK (stock_quantity_unit = 'pills'),
    pills_per_strip         INTEGER NOT NULL DEFAULT 1 CHECK (pills_per_strip >= 1),
    strips_per_box          INTEGER,
    is_divisible            BOOLEAN NOT NULL DEFAULT FALSE,
    is_prescription_required BOOLEAN NOT NULL DEFAULT FALSE,
    schedule_type           TEXT NOT NULL DEFAULT 'General',
    pack_format_raw         TEXT NOT NULL DEFAULT '',
    source_license          TEXT NOT NULL DEFAULT 'MIT',
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS catalog_items_barcode_key
    ON catalog_items (barcode);

CREATE INDEX IF NOT EXISTS catalog_items_name_company_unit_idx
    ON catalog_items (name, company, unit);

-- ---------------------------------------------------------------------------
-- 3. Mutable per-store overlay.
--    One row per physical batch of a catalog item. stock_quantity is ALWAYS
--    the number of single pills/pieces, never strips/containers.
--
--    expiry_date is month/year only in YYYY-MM form (no artificial day).
--    local_id keeps offline upserts idempotent for a device. The natural key
--    (store_id, catalog_id, batch_number, expiry_date) prevents duplicate
--    batches when the same bill is imported twice.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS store_stock (
    store_id        TEXT NOT NULL,
    catalog_id      TEXT NOT NULL REFERENCES catalog_items (catalog_id),
    local_id        BIGINT NOT NULL,
    batch_number    TEXT NOT NULL,
    mfg_date        TEXT NOT NULL DEFAULT '',
    expiry_date     TEXT NOT NULL,
    purchase_price  NUMERIC(12, 2) NOT NULL DEFAULT 0 CHECK (purchase_price >= 0),
    mrp             NUMERIC(12, 2) NOT NULL DEFAULT 0 CHECK (mrp >= 0),
    stock_quantity  INTEGER NOT NULL DEFAULT 0 CHECK (stock_quantity >= 0),
    updated_at      BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id, local_id),
    CONSTRAINT store_stock_natural_key UNIQUE (store_id, catalog_id, batch_number, expiry_date)
);

CREATE INDEX IF NOT EXISTS store_stock_catalog_idx
    ON store_stock (store_id, catalog_id);

-- ---------------------------------------------------------------------------
-- 4. Explicitly keep the existing operational tables.
--    No DROP is issued for these.
--      merchants, company_catalog, cloud_sales_invoices, cloud_sales_items,
--      cloud_expenses, login_support_tickets
--
-- RLS remains disabled for phase 1. The app must always include
-- store_id=eq.<logged store id> in reads and writes. Enabling RLS before
-- Supabase Auth exists would block the anon-key app entirely.
-- ---------------------------------------------------------------------------
