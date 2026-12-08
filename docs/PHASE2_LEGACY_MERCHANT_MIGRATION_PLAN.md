# Phase 2 Legacy Merchant Migration Plan

## Why this is needed

Phase 2 moves trust to Supabase Auth + JWT + RLS. The app now logs in via Supabase Auth and resolves store access by `merchants.auth_user_id = auth.uid()`. Existing merchant rows created before Phase 2 may have no `auth_user_id`, so they cannot use the new login flow until migrated.

`supabase_schema_phase2.sql` adds auth mapping columns and RLS; it does **not** create Supabase Auth users for existing merchants.

---

## 1. Inventory and classification

Run before migration and export results.

```sql
select
  store_id,
  username,
  shop_name,
  plan_status,
  plan_expiry_date,
  auth_user_id,
  auth_email,
  password_hash,
  case
    when auth_user_id is not null then 'already_bound'
    when coalesce(nullif(password_hash,''), 'PENDING_REGISTRATION') = 'PENDING_REGISTRATION' then 'pending_registration'
    else 'legacy_needs_auth_binding'
  end as migration_class
from public.merchants
order by signup_date desc nulls last;
```

### Classes

| Class | Meaning | Action |
|---|---|---|
| `already_bound` | Has `auth_user_id` | No auth migration; verify login/RLS. |
| `pending_registration` | Admin created, merchant never completed registration | Can be claimed by normal Phase 2 signup/claim flow once app+SQL deployed. |
| `legacy_needs_auth_binding` | Old merchant with password hash but no Auth user | Needs controlled migration before strict cutover. |

Also identify special rows:
- `store_id = 'ADMIN'` or admin username/email row.
- Suspended/expired stores.
- Rows with blank/invalid `store_id`.
- Duplicate logical stores (same shop/phone, different store IDs) - do not auto-merge.

## 2. Migration strategy options

### Option A: Controlled re-claim (preferred for small user base)

**Use when:** merchant count is small and you can coordinate sign-in/registration.

1. Deploy Phase 2 SQL + app.
2. For each legacy store, admin verifies owner identity (WhatsApp/phone/support ticket).
3. Merchant uses app signup/claim flow with same Store ID. `claim_merchant_store` binds `auth_user_id` only when store is pending/unbound per current RPC rules.
4. If old `password_hash` is not `PENDING_REGISTRATION`, current RPC rejects claim as already registered. For these rows, admin must perform Option B or a targeted SQL-assisted bind after creating Auth user.

**Pros:** uses normal app flow. **Cons:** legacy registered rows need admin intervention due to claim guard.

### Option B: Admin-assisted Auth user creation + bind (recommended for legacy registered rows)

**Use when:** existing registered merchants must keep Store ID and plan/data.

For each legacy store:
1. Confirm owner identity.
2. Create Supabase Auth user with email `lower(store_id)@btm.app` (or current `STORE_EMAIL_DOMAIN`) and a temporary password communicated securely, or have merchant set password during assisted session.
3. Obtain new `auth.users.id`.
4. Bind merchant row:
   ```sql
   update public.merchants
   set auth_user_id = '<AUTH_USER_UUID>',
       auth_email = lower(store_id) || '@btm.app',
       username = coalesce(username, lower(store_id)),
       password_hash = 'SUPABASE_AUTH'
   where upper(store_id) = '<STORE_ID>'
     and auth_user_id is null;
   ```
5. Merchant signs in with Store ID + new password; force password change after first login if using temp password (operational process; app currently has reset flow).
6. Ensure `device_id`, `security_answer_hash/salt`, and plan fields are correct.

**Caution:** Do not guess passwords. Legacy password hashes in old format are not Supabase Auth passwords. Password reset/re-creation is required.

### Option C: Staged compatibility window (not implemented)

Would require temporary dual-auth backend support. Avoid unless user base is large; adds security complexity.

## 3. Special cases

- **Admin account:** Ensure admin has Supabase Auth user. `is_btm_admin()` allows `store_id='ADMIN'` or username `ansarikashif328@gmail.com`. Bind admin merchant row and test admin RPCs.
- **Pending registration stores:** No migration needed; normal claim flow works.
- **Suspended/expired stores:** Can bind auth, but entitlement should remain denied until plan updated.
- **Missing security answer:** Phase 2 reset requires `security_answer_hash`. Before enabling self-service reset for legacy stores, collect/set security answer through a secure admin process and hash it server-side.
- **Device lock:** Existing `device_id` behavior may need review under RLS/JWT model; test before cutover.
- **Store ID normalization:** Use uppercase Store ID in `merchants.store_id`; auth email is lowercase `store-id@btm.app`.

## 4. Dry-run checklist (staging)

- [ ] Copy production-like merchant subset to staging.
- [ ] Run Phase 2 SQL.
- [ ] Migrate 1 admin + 2 legacy registered + 1 pending + 1 suspended merchant.
- [ ] Validate each class can/cannot login as expected.
- [ ] Validate store data visibility unchanged after binding (same `store_id`).
- [ ] Validate RLS isolation between two bound stores.
- [ ] Record time per store and support steps.

## 5. Production rollout

- [ ] Put app/backend change notice in support channel.
- [ ] Apply SQL during low-traffic window.
- [ ] Migrate admin first.
- [ ] Migrate high-priority/active stores in batches.
- [ ] For un-migrated legacy stores, provide clear support message: "Account upgrade required; contact admin to rebind Store ID."
- [ ] Track progress:
  ```sql
  select
    count(*) filter (where auth_user_id is not null) as bound,
    count(*) filter (where auth_user_id is null and coalesce(nullif(password_hash,''),'PENDING_REGISTRATION') <> 'PENDING_REGISTRATION') as legacy_unbound,
    count(*) filter (where auth_user_id is null and coalesce(nullif(password_hash,''),'PENDING_REGISTRATION') = 'PENDING_REGISTRATION') as pending
  from public.merchants;
  ```

## 6. Verification after migration

- [ ] Bound merchant can sign in with Store ID + password.
- [ ] `get_catalog_access` returns expected result for plan state.
- [ ] Store can read/write own `store_stock`, invoices, items, expenses.
- [ ] Store cannot access another store's rows.
- [ ] Security question reset works (where hash is set).
- [ ] Admin dashboard lists merchants and admin RPCs work.

## 7. Risks

- **User lockout:** highest risk if RLS/JWT deployed before legacy binding plan. Mitigate with staging, batched rollout, and support script.
- **Password incompatibility:** old local/Supabase password hashes are not Supabase Auth credentials. Users will need password set/reset through controlled flow.
- **Wrong auth binding:** binding wrong `auth_user_id` to store exposes wrong account; require identity verification and audit log.
- **Email confirmation/domain mismatch:** disable confirmation; keep `STORE_EMAIL_DOMAIN` consistent with SQL claim RPC.
- **Support load:** prepare WhatsApp/admin script and expected turnaround.