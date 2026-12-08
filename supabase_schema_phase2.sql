-- BTM Pharmacy Phase 2: Supabase Auth + per-store RLS + server-side entitlement
--
-- Run this AFTER supabase_schema_v2.sql in the Supabase SQL editor.
-- This migration keeps the user-facing Store ID + password flow, but moves
-- authentication to Supabase Auth and enforces per-store isolation with RLS.
--
-- IMPORTANT
-- 1. Existing merchants need an auth.users account before they can use Auth login.
--    New signups are handled by the app + claim_merchant_store RPC below.
-- 2. The app should send the user's Supabase JWT as Authorization: Bearer <token>.
-- 3. Admin dashboard operations are exposed through SECURITY DEFINER RPCs.
-- 4. Security answers are stored as salted SHA-256 hashes, never plaintext.

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------------
-- 1. Merchants: add Auth mapping and harden sensitive columns
-- ---------------------------------------------------------------------------
alter table public.merchants
  add column if not exists auth_user_id uuid unique references auth.users(id) on delete set null,
  add column if not exists auth_email text,
  add column if not exists security_answer_hash text not null default '',
  add column if not exists security_answer_salt text not null default '';

-- Backfill hashed security answers from legacy plaintext column, then drop plaintext.
do $$
begin
  if exists (
    select 1
    from information_schema.columns
    where table_schema = 'public'
      and table_name = 'merchants'
      and column_name = 'security_answer'
  ) then
    update public.merchants
    set
      security_answer_salt = coalesce(nullif(security_answer_salt, ''), encode(gen_random_bytes(16), 'hex')),
      security_answer_hash = case
        when coalesce(nullif(security_answer_hash, ''), '') <> '' then security_answer_hash
        when coalesce(nullif(trim(security_answer), ''), '') = '' then ''
        else encode(
          digest(
            coalesce(nullif(security_answer_salt, ''), encode(gen_random_bytes(16), 'hex')) || ':' || lower(trim(security_answer)),
            'sha256'
          ),
          'hex'
        )
      end
    where coalesce(nullif(trim(security_answer), ''), '') <> ''
      and coalesce(nullif(security_answer_hash, ''), '') = '';

    alter table public.merchants drop column security_answer;
  end if;
end $$;

create index if not exists merchants_auth_user_id_idx on public.merchants(auth_user_id);

-- ---------------------------------------------------------------------------
-- 2. Helper functions
-- ---------------------------------------------------------------------------
create or replace function public.current_store_id()
returns text
language sql
stable
security definer
set search_path = public
as $$
  select upper(m.store_id)
  from public.merchants m
  where m.auth_user_id = auth.uid()
  limit 1;
$$;

revoke all on function public.current_store_id() from public;
grant execute on function public.current_store_id() to authenticated;

create or replace function public.is_btm_admin()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1
    from public.merchants m
    where m.auth_user_id = auth.uid()
      and (
        lower(coalesce(m.username, '')) = 'ansarikashif328@gmail.com'
        or upper(coalesce(m.store_id, '')) = 'ADMIN'
      )
  );
$$;

revoke all on function public.is_btm_admin() from public;
grant execute on function public.is_btm_admin() to authenticated;

create or replace function public.hash_security_answer(p_salt text, p_answer text)
returns text
language sql
immutable
as $$
  select encode(digest(coalesce(p_salt, '') || ':' || lower(trim(coalesce(p_answer, ''))), 'sha256'), 'hex');
$$;

-- ---------------------------------------------------------------------------
-- 3. Auth claim RPC - binds a newly created Auth user to an admin-created store
-- ---------------------------------------------------------------------------
create or replace function public.claim_merchant_store(
  p_store_id text,
  p_password_hash text,
  p_shop_name text default '',
  p_device_id text default '',
  p_security_question text default 'What city is your medical store located in?',
  p_security_answer text default ''
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_email text := lower(coalesce(auth.jwt() ->> 'email', ''));
  v_store text := upper(trim(coalesce(p_store_id, '')));
  v_expected_email text := lower(v_store) || '@btm.app';
  v_existing_auth uuid;
  v_existing_hash text;
  v_salt text := encode(gen_random_bytes(16), 'hex');
  v_answer_hash text := '';
begin
  if v_uid is null then
    return jsonb_build_object('ok', false, 'message', 'Sign in with Supabase Auth before claiming a store.');
  end if;
  if v_store = '' then
    return jsonb_build_object('ok', false, 'message', 'Store ID is required.');
  end if;
  if v_email <> v_expected_email then
    return jsonb_build_object('ok', false, 'message', 'Auth email does not match this Store ID.');
  end if;
  if length(trim(coalesce(p_password_hash, ''))) < 20 then
    return jsonb_build_object('ok', false, 'message', 'Password hash is missing.');
  end if;
  if trim(coalesce(p_security_answer, '')) = '' then
    return jsonb_build_object('ok', false, 'message', 'Security answer is required.');
  end if;

  select auth_user_id, password_hash
  into v_existing_auth, v_existing_hash
  from public.merchants
  where upper(store_id) = v_store
  for update;

  if not found then
    return jsonb_build_object('ok', false, 'message', 'Invalid Store ID. Ask admin to create it first.');
  end if;

  if v_existing_auth is not null and v_existing_auth <> v_uid then
    return jsonb_build_object('ok', false, 'message', 'This Store ID is already registered. Please sign in.');
  end if;

  if v_existing_auth is null and coalesce(nullif(v_existing_hash, ''), 'PENDING_REGISTRATION') <> 'PENDING_REGISTRATION' then
    return jsonb_build_object('ok', false, 'message', 'This Store ID is already registered. Please sign in.');
  end if;

  v_answer_hash := public.hash_security_answer(v_salt, p_security_answer);

  update public.merchants
  set
    auth_user_id = v_uid,
    auth_email = v_email,
    username = lower(v_store),
    password_hash = trim(p_password_hash),
    shop_name = coalesce(nullif(trim(p_shop_name), ''), shop_name),
    device_id = case
      when coalesce(nullif(trim(p_device_id), ''), '') <> '' then trim(p_device_id)
      else device_id
    end,
    plan_status = case when lower(coalesce(plan_status, 'pending')) = 'pending' then 'trial' else plan_status end,
    signup_date = coalesce(signup_date, now()),
    security_question = coalesce(nullif(trim(p_security_question), ''), security_question),
    security_answer_salt = v_salt,
    security_answer_hash = v_answer_hash,
    qa_change_count = 0,
    qa_change_reset_date = now(),
    failed_login_attempts = 0,
    lockout_until = null
  where upper(store_id) = v_store;

  return jsonb_build_object('ok', true, 'message', 'Store account registered successfully.');
end;
$$;

revoke all on function public.claim_merchant_store(text, text, text, text, text, text) from public;
grant execute on function public.claim_merchant_store(text, text, text, text, text, text) to authenticated;

-- ---------------------------------------------------------------------------
-- 4. Security question / recovery RPCs
-- ---------------------------------------------------------------------------
create or replace function public.get_security_question(p_store_id text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store text := upper(trim(coalesce(p_store_id, '')));
  v_question text;
  v_lockout timestamptz;
begin
  select security_question, lockout_until
  into v_question, v_lockout
  from public.merchants
  where upper(store_id) = v_store;

  if not found then
    return jsonb_build_object('ok', false, 'message', 'ID not found.');
  end if;
  if v_lockout is not null and v_lockout > now() then
    return jsonb_build_object(
      'ok', false,
      'message', 'Account locked. Try again in ' || greatest(1, ceil(extract(epoch from (v_lockout - now())) / 60))::int || ' mins.'
    );
  end if;
  return jsonb_build_object(
    'ok', true,
    'question', coalesce(nullif(v_question, ''), 'What city is your medical store located in?')
  );
end;
$$;

revoke all on function public.get_security_question(text) from public;
grant execute on function public.get_security_question(text) to anon, authenticated;

create or replace function public.verify_security_answer(
  p_store_id text,
  p_answer text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store text := upper(trim(coalesce(p_store_id, '')));
  v_salt text;
  v_hash text;
  v_lockout timestamptz;
begin
  select security_answer_salt, security_answer_hash, lockout_until
  into v_salt, v_hash, v_lockout
  from public.merchants
  where upper(store_id) = v_store
  for update;

  if not found then
    return jsonb_build_object('ok', false, 'message', 'ID not found.');
  end if;
  if v_lockout is not null and v_lockout > now() then
    return jsonb_build_object('ok', false, 'message', 'Account locked. Try again later.');
  end if;
  if coalesce(v_hash, '') = '' then
    return jsonb_build_object('ok', false, 'message', 'Security answer is not set for this store.');
  end if;
  if public.hash_security_answer(v_salt, p_answer) <> v_hash then
    return jsonb_build_object('ok', false, 'message', 'Incorrect security answer.');
  end if;
  return jsonb_build_object('ok', true, 'message', 'Security answer verified.');
end;
$$;

revoke all on function public.verify_security_answer(text, text) from public;
grant execute on function public.verify_security_answer(text, text) to anon, authenticated;

-- Phase 2 password reset: verify answer, then set Supabase Auth password.
-- This requires the function owner to have rights on auth.users (works in Supabase SQL editor).
create or replace function public.verify_and_reset_password(
  p_store_id text,
  p_answer text,
  p_new_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth, extensions
as $$
declare
  v_store text := upper(trim(coalesce(p_store_id, '')));
  v_uid uuid;
  v_salt text;
  v_hash text;
  v_lockout timestamptz;
  v_attempts int;
begin
  if length(trim(coalesce(p_new_password, ''))) < 6 then
    return jsonb_build_object('ok', false, 'message', 'Password must be at least 6 characters.');
  end if;

  select auth_user_id, security_answer_salt, security_answer_hash, lockout_until, failed_login_attempts
  into v_uid, v_salt, v_hash, v_lockout, v_attempts
  from public.merchants
  where upper(store_id) = v_store
  for update;

  if not found then
    return jsonb_build_object('ok', false, 'message', 'ID not found.');
  end if;
  if v_uid is null then
    return jsonb_build_object('ok', false, 'message', 'Store is not registered with Supabase Auth yet.');
  end if;
  if v_lockout is not null and v_lockout > now() then
    return jsonb_build_object('ok', false, 'message', 'Account locked. Try again later.');
  end if;
  if coalesce(v_hash, '') = '' then
    return jsonb_build_object('ok', false, 'message', 'Security answer is not set for this store.');
  end if;

  if public.hash_security_answer(v_salt, p_answer) <> v_hash then
    v_attempts := coalesce(v_attempts, 0) + 1;
    update public.merchants
    set failed_login_attempts = v_attempts,
        lockout_until = case when v_attempts >= 5 then now() + interval '10 minutes' else lockout_until end
    where upper(store_id) = v_store;
    return jsonb_build_object('ok', false, 'message', 'Incorrect security answer.');
  end if;

  update auth.users
  set encrypted_password = extensions.crypt(trim(p_new_password), extensions.gen_salt('bf')),
      updated_at = now()
  where id = v_uid;

  if not found then
    return jsonb_build_object('ok', false, 'message', 'Auth user not found. Contact admin.');
  end if;

  update public.merchants
  set failed_login_attempts = 0,
      lockout_until = null,
      password_hash = 'SUPABASE_AUTH'
  where upper(store_id) = v_store;

  return jsonb_build_object('ok', true, 'message', 'Password reset successful. You can sign in now.');
exception
  when insufficient_privilege then
    return jsonb_build_object('ok', false, 'message', 'Server cannot reset Auth password. Run the Phase 2 SQL migration as project owner.');
  when others then
    return jsonb_build_object('ok', false, 'message', 'Password reset failed: ' || SQLERRM);
end;
$$;

revoke all on function public.verify_and_reset_password(text, text, text) from public;
grant execute on function public.verify_and_reset_password(text, text, text) to anon, authenticated;

-- ---------------------------------------------------------------------------
-- 5. Catalog entitlement RPC
-- ---------------------------------------------------------------------------
create or replace function public.get_catalog_access()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_store text;
  v_status text;
  v_hash text;
  v_expiry timestamptz;
  v_days int := 0;
begin
  if public.is_btm_admin() then
    return jsonb_build_object('allowed', true, 'reason', 'Super admin lifetime access', 'planType', 'ADMIN_LIFETIME', 'daysRemaining', 99999);
  end if;

  select upper(store_id), plan_status, password_hash, plan_expiry_date
  into v_store, v_status, v_hash, v_expiry
  from public.merchants
  where auth_user_id = v_uid
  limit 1;

  if v_store is null then
    return jsonb_build_object('allowed', false, 'reason', 'Sign in to a registered store first.', 'planType', 'INACTIVE', 'daysRemaining', 0);
  end if;
  if coalesce(nullif(v_hash, ''), 'PENDING_REGISTRATION') = 'PENDING_REGISTRATION' then
    return jsonb_build_object('allowed', false, 'reason', 'Store registration is incomplete. Contact admin.', 'planType', 'INACTIVE', 'daysRemaining', 0);
  end if;
  if lower(coalesce(v_status, '')) <> 'active' then
    return jsonb_build_object('allowed', false, 'reason', 'An active plan is required to unlock the catalog.', 'planType', upper(coalesce(v_status, 'INACTIVE')), 'daysRemaining', 0);
  end if;
  if v_expiry is null or v_expiry <= now() then
    return jsonb_build_object('allowed', false, 'reason', 'Your plan has expired.', 'planType', upper(coalesce(v_status, 'INACTIVE')), 'daysRemaining', 0);
  end if;
  v_days := greatest(0, ceil(extract(epoch from (v_expiry - now())) / 86400)::int);
  return jsonb_build_object('allowed', true, 'reason', 'Catalog unlocked', 'planType', upper(v_status), 'daysRemaining', v_days);
end;
$$;

revoke all on function public.get_catalog_access() from public;
grant execute on function public.get_catalog_access() to authenticated;

-- ---------------------------------------------------------------------------
-- 5b. Authenticated store security question update
-- ---------------------------------------------------------------------------
create or replace function public.update_security_question(
  p_question text,
  p_answer text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_store text;
  v_count int := 0;
  v_reset timestamptz;
  v_salt text := encode(gen_random_bytes(16), 'hex');
begin
  if v_uid is null then
    return jsonb_build_object('ok', false, 'message', 'Sign in required.');
  end if;
  if trim(coalesce(p_question, '')) = '' or trim(coalesce(p_answer, '')) = '' then
    return jsonb_build_object('ok', false, 'message', 'Question and Answer cannot be empty.');
  end if;

  select upper(store_id), coalesce(qa_change_count, 0), qa_change_reset_date
  into v_store, v_count, v_reset
  from public.merchants
  where auth_user_id = v_uid
  for update;

  if v_store is null then
    return jsonb_build_object('ok', false, 'message', 'Store not found.');
  end if;

  if v_reset is not null and v_reset <= now() - interval '30 days' then
    v_count := 0;
  end if;
  if v_count >= 3 then
    return jsonb_build_object('ok', false, 'message', 'Limit Reached: You can only change security question 3 times a month.');
  end if;

  v_count := v_count + 1;
  update public.merchants
  set security_question = trim(p_question),
      security_answer_salt = v_salt,
      security_answer_hash = public.hash_security_answer(v_salt, p_answer),
      qa_change_count = v_count,
      qa_change_reset_date = coalesce(case when v_reset is null or v_reset <= now() - interval '30 days' then now() else v_reset end, now())
  where auth_user_id = v_uid;

  return jsonb_build_object('ok', true, 'message', 'Security question updated! (' || v_count || '/3 used this month)');
end;
$$;

revoke all on function public.update_security_question(text, text) from public;
grant execute on function public.update_security_question(text, text) to authenticated;

-- ---------------------------------------------------------------------------
-- 6. Admin RPCs (authenticated admin only)
-- ---------------------------------------------------------------------------
create or replace function public.admin_create_store(
  p_store_id text,
  p_shop_name text default '',
  p_phone text default '',
  p_plan_status text default 'trial'
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store text := upper(trim(coalesce(p_store_id, '')));
begin
  if not public.is_btm_admin() then
    return jsonb_build_object('ok', false, 'message', 'Admin access required.');
  end if;
  if v_store = '' then
    return jsonb_build_object('ok', false, 'message', 'Store ID is required.');
  end if;
  insert into public.merchants (store_id, username, password_hash, shop_name, plan_status, signup_date)
  values (
    v_store,
    lower(v_store),
    'PENDING_REGISTRATION',
    coalesce(nullif(trim(p_shop_name), ''), 'Pharmacy Store ' || v_store),
    lower(coalesce(nullif(trim(p_plan_status), ''), 'pending')),
    now()
  )
  on conflict (store_id) do update
  set shop_name = excluded.shop_name,
      plan_status = case
        when public.merchants.auth_user_id is null then excluded.plan_status
        else public.merchants.plan_status
      end;
  return jsonb_build_object('ok', true, 'message', 'Store ID created.');
end;
$$;

revoke all on function public.admin_create_store(text, text, text, text) from public;
grant execute on function public.admin_create_store(text, text, text, text) to authenticated;

create or replace function public.admin_grant_subscription(p_store_id text, p_days int)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store text := upper(trim(coalesce(p_store_id, '')));
  v_days int := greatest(1, coalesce(p_days, 1));
  v_expiry timestamptz := now() + make_interval(days => v_days);
begin
  if not public.is_btm_admin() then
    return jsonb_build_object('ok', false, 'message', 'Admin access required.');
  end if;
  update public.merchants
  set plan_status = 'active', plan_expiry_date = v_expiry
  where upper(store_id) = v_store;
  if not found then
    return jsonb_build_object('ok', false, 'message', 'Store not found.');
  end if;
  return jsonb_build_object('ok', true, 'message', 'Subscription granted.', 'expiry', v_expiry);
end;
$$;

revoke all on function public.admin_grant_subscription(text, int) from public;
grant execute on function public.admin_grant_subscription(text, int) to authenticated;

create or replace function public.admin_set_subscription_state(p_store_id text, p_status text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store text := upper(trim(coalesce(p_store_id, '')));
  v_status text := lower(trim(coalesce(p_status, '')));
begin
  if not public.is_btm_admin() then
    return jsonb_build_object('ok', false, 'message', 'Admin access required.');
  end if;
  if v_status not in ('active', 'trial', 'suspended', 'expired', 'pending') then
    return jsonb_build_object('ok', false, 'message', 'Invalid status.');
  end if;
  update public.merchants
  set plan_status = v_status
  where upper(store_id) = v_store;
  if not found then
    return jsonb_build_object('ok', false, 'message', 'Store not found.');
  end if;
  return jsonb_build_object('ok', true, 'message', 'Status updated.');
end;
$$;

revoke all on function public.admin_set_subscription_state(text, text) from public;
grant execute on function public.admin_set_subscription_state(text, text) to authenticated;

-- ---------------------------------------------------------------------------
-- 7. RLS
-- ---------------------------------------------------------------------------
alter table public.merchants enable row level security;
alter table public.store_stock enable row level security;
alter table public.cloud_sales_invoices enable row level security;
alter table public.cloud_sales_items enable row level security;
alter table public.cloud_expenses enable row level security;
alter table public.login_support_tickets enable row level security;
alter table public.catalog_items enable row level security;
alter table public.company_catalog enable row level security;

-- Catalog is read-only to authenticated users; writes are admin/service-role only.
drop policy if exists catalog_items_read on public.catalog_items;
create policy catalog_items_read on public.catalog_items
  for select to authenticated
  using (true);

drop policy if exists company_catalog_read on public.company_catalog;
create policy company_catalog_read on public.company_catalog
  for select to anon, authenticated
  using (is_active = true);

-- Merchant row: owner can read own; admin can read all.
drop policy if exists merchants_owner_read on public.merchants;
create policy merchants_owner_read on public.merchants
  for select to authenticated
  using (auth_user_id = auth.uid() or public.is_btm_admin());

drop policy if exists merchants_owner_update on public.merchants;
create policy merchants_owner_update on public.merchants
  for update to authenticated
  using (auth_user_id = auth.uid() or public.is_btm_admin())
  with check (auth_user_id = auth.uid() or public.is_btm_admin());

-- Per-store data: only owner store or admin.
drop policy if exists store_stock_owner_all on public.store_stock;
create policy store_stock_owner_all on public.store_stock
  for all to authenticated
  using (upper(store_id) = public.current_store_id() or public.is_btm_admin())
  with check (upper(store_id) = public.current_store_id() or public.is_btm_admin());

drop policy if exists sales_invoices_owner_all on public.cloud_sales_invoices;
create policy sales_invoices_owner_all on public.cloud_sales_invoices
  for all to authenticated
  using (upper(store_id) = public.current_store_id() or public.is_btm_admin())
  with check (upper(store_id) = public.current_store_id() or public.is_btm_admin());

drop policy if exists sales_items_owner_all on public.cloud_sales_items;
create policy sales_items_owner_all on public.cloud_sales_items
  for all to authenticated
  using (upper(store_id) = public.current_store_id() or public.is_btm_admin())
  with check (upper(store_id) = public.current_store_id() or public.is_btm_admin());

drop policy if exists expenses_owner_all on public.cloud_expenses;
create policy expenses_owner_all on public.cloud_expenses
  for all to authenticated
  using (upper(store_id) = public.current_store_id() or public.is_btm_admin())
  with check (upper(store_id) = public.current_store_id() or public.is_btm_admin());

-- Support tickets: allow insert from app before/after auth; admin can read.
drop policy if exists login_support_insert on public.login_support_tickets;
create policy login_support_insert on public.login_support_tickets
  for insert to anon, authenticated
  with check (true);

drop policy if exists login_support_admin_read on public.login_support_tickets;
create policy login_support_admin_read on public.login_support_tickets
  for select to authenticated
  using (public.is_btm_admin());
