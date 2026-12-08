-- Point 8: optional company-name dictionary for package-label OCR.
-- Run this in Supabase SQL editor. The app only reads active names.

create table if not exists public.company_catalog (
    id bigint generated always as identity primary key,
    name text not null unique,
    is_active boolean not null default true,
    updated_at timestamptz not null default now()
);

alter table public.company_catalog enable row level security;

drop policy if exists "Public can read active company names" on public.company_catalog;

create policy "Public can read active company names"
on public.company_catalog
for select
to anon, authenticated
using (is_active = true);

grant select on table public.company_catalog to anon, authenticated;

-- Add only company names here. Do not add medicines, prices, stock or customer data.
-- Example:
-- insert into public.company_catalog (name)
-- values ('Cipla'), ('Sun Pharmaceutical'), ('Torrent Pharmaceuticals')
-- on conflict (name) do nothing;
