# Phase 2 Supabase Deployment Checklist

## Scope
Deploy Phase 2 backend security for BTM Pharmacy: Supabase Auth (Store ID + password UX), JWT-backed RLS, server-side entitlement, hashed security answers, and admin RPCs.

**Code already implemented in app:** `SupabaseManager.kt` uses Supabase Auth with internal email mapping `STORE_ID -> store-id@btm.app`, JWT session storage, `claim_merchant_store`, `get_catalog_access`, admin RPCs, and JWT-backed sync/restore. Nav gate uses `SupabaseManager.isLoggedIn()`.

**SQL to apply:** `supabase_schema_v2.sql` (prereq, if not already), `supabase_expiry_month_migration.sql` (if pending), `supabase_schema_phase2.sql`.

---

## 1. Preflight (before touching production)

- [ ] **Owner access:** Confirm Supabase project owner/admin SQL Editor access. `verify_and_reset_password` updates `auth.users` and requires owner/privileged execution.
- [ ] **Backup:** Take Supabase database backup/snapshot. Export at minimum: `merchants`, `store_stock`, `cloud_sales_invoices`, `cloud_sales_items`, `cloud_expenses`, `login_support_tickets`, `catalog_items`, `company_catalog`.
- [ ] **App baseline:** Confirm release build passes locally with JDK 21:
  ```powershell
  $env:JAVA_HOME='C:\Users\ansar\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2'; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"
  & 'C:\Users\ansar\.gradle\wrapper\dists\gradle-8.9-bin\90cnw93cvbtalezasaz0blq0a\gradle-8.9\bin\gradle.bat' clean assembleDebug testDebugUnitTest --no-daemon
  ```
- [ ] **Identify legacy merchants:** Run and save results:
  ```sql
  select store_id, plan_status, auth_user_id, password_hash, plan_expiry_date
  from public.merchants
  order by signup_date desc;
  ```
  Any row with `auth_user_id is null` needs legacy migration before that store can use Phase 2 login.
- [ ] **Staging first:** Apply on staging/test Supabase project before production.

## 2. Supabase Auth configuration

- [ ] **Enable Email/Password provider:** Auth > Providers > Email.
- [ ] **Disable email confirmation:** Required for Store ID-only shops (no Gmail). The app maps `RAJU-1042` to `raju-1042@btm.app`; confirmation emails would go to a non-existent inbox and block signup.
  - If you later want real email, change product flow; do not enable confirmation without app changes.
- [ ] **Password policy:** Minimum 6 chars matches app; consider stronger server-side policy.
- [ ] **Internal email domain decision:** Current code uses `@btm.app` (`SupabaseManager.STORE_EMAIL_DOMAIN`). Before creating real production accounts, confirm this domain is acceptable/controlled. Changing it later requires migrating auth users/emails.
- [ ] **Rate limits:** Review Supabase Auth rate limits for signup/login/recovery to reduce brute-force risk.

## 3. SQL migrations (in order)

Run in Supabase SQL Editor as owner. Review output/errors after each script.

- [ ] **Prereq:** `supabase_schema_v2.sql` already applied (catalog_items/store_stock/sales/expenses/company_catalog/merchants base schema).
- [ ] **Expiry migration (if pending):** Run `supabase_expiry_month_migration.sql`.
  - Verifies: `catalog_items.expiry_date` and `store_stock.expiry_date` default/check `YYYY-MM`.
  - Safe to run after app v13; subscription `plan_expiry_date` untouched.
- [ ] **Phase 2 migration:** Run `supabase_schema_phase2.sql`.
  - Adds `merchants.auth_user_id/auth_email/security_answer_hash/salt`, backfills legacy plaintext `security_answer`, drops plaintext column.
  - Creates helpers: `current_store_id()`, `is_btm_admin()`, `hash_security_answer()`.
  - Creates RPCs: `claim_merchant_store`, `get_security_question`, `verify_security_answer`, `verify_and_reset_password`, `get_catalog_access`, `update_security_question`, `admin_create_store`, `admin_grant_subscription`, `admin_set_subscription_state`.
  - Enables RLS and policies on merchants, store_stock, cloud_sales_invoices, cloud_sales_items, cloud_expenses, login_support_tickets, catalog_items, company_catalog.

## 4. Post-deploy verification (SQL)

- [ ] **RLS enabled:**
  ```sql
  select relname, relrowsecurity
  from pg_class
  where relname in (
    'merchants','store_stock','cloud_sales_invoices','cloud_sales_items',
    'cloud_expenses','login_support_tickets','catalog_items','company_catalog'
  );
  ```
  All should be `true`.

- [ ] **Policies exist:** `select tablename, policyname, cmd, roles from pg_policies where schemaname='public' order by tablename, policyname;`

- [ ] **RPCs exist/granted:** `select proname from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='public' and proname in ('claim_merchant_store','get_security_question','verify_security_answer','verify_and_reset_password','get_catalog_access','update_security_question','admin_create_store','admin_grant_subscription','admin_set_subscription_state','current_store_id','is_btm_admin');`

- [ ] **No plaintext security answers:** `select column_name from information_schema.columns where table_schema='public' and table_name='merchants' and column_name='security_answer';` should return no rows.

- [ ] **Admin identity check:** Ensure intended admin merchant can be resolved by `is_btm_admin()` (store `ADMIN` or username `ansarikashif328@gmail.com`) and has/binds `auth_user_id` as planned.

## 5. App/Auth smoke checks (staging)

- [ ] Admin signs in with Supabase Auth and can create Store ID (`admin_create_store` RPC).
- [ ] New merchant signs up with Store ID + password; app creates Auth user `store-id@btm.app`, claims store, gets JWT.
- [ ] Catalog entitlement: active unexpired registered store gets `allowed=true` from `get_catalog_access`; inactive/expired/incomplete gets denied.
- [ ] RLS isolation: Store A JWT cannot select/update Store B `store_stock`, invoices, items, expenses.
- [ ] Sync/restore works with JWT for own store.
- [ ] Security question reset: `verify_and_reset_password` resets Auth password; user can sign in with new password.

## 6. Rollback / stop criteria

**Stop and rollback if:**
- Existing merchants are locked out and no migration path is ready.
- `verify_and_reset_password` fails with privilege errors on `auth.users`.
- RLS blocks legitimate store reads/writes after JWT login.
- Admin cannot access admin RPCs.

**Rollback options:**
- Restore DB backup/snapshot (cleanest).
- If partial: disable RLS on affected tables temporarily (`alter table ... disable row level security;`) only as emergency mitigation; this reopens Phase 1 trust model. Re-enable after fix.
- Revert app to previous APK only if backend remains compatible; Phase 2 app expects JWT/RPC behavior.

## 7. Known constraints

- **No Gmail required:** Store ID is identity; internal email is synthetic. Email confirmation must be off.
- **Legacy merchants:** `auth_user_id is null` rows cannot use Phase 2 JWT login until migrated/bound.
- **Admin account:** Admin must have Supabase Auth identity compatible with app login and `is_btm_admin()` logic.
- **`claim_merchant_store` domain:** Hardcodes `@btm.app`; must match `SupabaseManager.STORE_EMAIL_DOMAIN`.
- **Live deployment not performed by code changes:** SQL must be applied in Supabase. Device/ADB smoke tests still needed.