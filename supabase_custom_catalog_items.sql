-- BTM custom catalog items (manual add / bill import) - per store only.
-- Run this in Supabase SQL editor after supabase_schema_phase2.sql.
--
-- The bundled 3000-item master stays read-only. This table stores only items a
-- store created itself. store_id is always resolved server-side by RLS using
-- the authenticated merchant's JWT.

create extension if not exists pgcrypto;

-- Unstocked imported/custom batches must be excluded from low-stock alerts,
-- including after a cloud restore.
alter table public.store_stock
  add column if not exists stocked boolean not null default true;

create table if not exists public.custom_catalog_items (
  store_id text not null,
  local_id bigint not null default 0,
  catalog_id text not null,
  name text not null,
  company text not null default '',
  unit text not null default 'Strip (10 pills)',
  category text not null default 'Medicine',
  lookup_key text not null default '',
  source text not null default 'manual',
  created_at bigint not null default 0,
  updated_at bigint not null default 0,
  primary key (store_id, catalog_id)
);

create index if not exists custom_catalog_items_store_name_idx
  on public.custom_catalog_items (store_id, lower(name));

alter table public.custom_catalog_items enable row level security;

drop policy if exists custom_catalog_items_owner_all on public.custom_catalog_items;
create policy custom_catalog_items_owner_all on public.custom_catalog_items
  for all to authenticated
  using (upper(store_id) = public.current_store_id() or public.is_btm_admin())
  with check (upper(store_id) = public.current_store_id() or public.is_btm_admin());

grant all on public.custom_catalog_items to authenticated;
