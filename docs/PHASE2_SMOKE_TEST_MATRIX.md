# Phase 2 Smoke Test Matrix

## Purpose
Validate Phase 2 Supabase Auth + JWT + RLS + server-side entitlement before production rollout.

## Environment

| Field | Value |
|---|---|
| Date |  |
| Tester |  |
| App build/APK |  |
| Device/OS |  |
| Supabase project | staging / production |
| SQL applied | `supabase_schema_v2.sql`, `supabase_expiry_month_migration.sql` (if pending), `supabase_schema_phase2.sql` |
| Auth config | Email/Password enabled, email confirmation disabled |
| Notes |  |

## Test accounts

| Role | Store ID | Expected internal auth email | Plan/status | Notes |
|---|---|---|---|---|
| Admin | ADMIN / admin-mapped | per config | ADMIN_LIFETIME |  |
| Store A (new) |  | `<store>@btm.app` | trial/active |  |
| Store B (new) |  | `<store>@btm.app` | trial/active |  |
| Legacy unbound |  | n/a until migrated | existing |  |
| Suspended/expired |  |  | suspended/expired |  |

---

## Matrix

Use: **Pass / Fail / Blocked / N/A**. Attach screenshots/logs for failures.

| ID | Area | Precondition | Steps | Expected result | Actual | Status | Evidence |
|---|---|---|---|---|---|---|---|
| A1 | Auth config | Supabase Auth configured | Check Email provider and confirmation setting | Email/Password on; confirmation off for no-Gmail Store ID flow |  |  |  |
| A2 | Admin create store | Admin signed in with valid JWT | Admin creates Store ID from app | `admin_create_store` succeeds; merchant row exists with `PENDING_REGISTRATION`/expected status |  |  |  |
| A3 | Signup/claim | Admin-created pending Store ID | Merchant registers with Store ID + password + security Q/A | Supabase Auth user created as `store-id@btm.app`; `claim_merchant_store` binds `auth_user_id`; app receives session |  |  |  |
| A4 | Login | Registered store | Sign out, sign in with Store ID + password | JWT session stored; nav enters app; `isLoggedIn` true |  |  |  |
| A5 | Wrong password | Registered store | Sign in with wrong password | Login rejected; no valid session; no sensitive leak |  |  |  |
| A6 | Pending store | Admin-created, not claimed | Sign in before claim | Clear error: pending registration / claim required |  |  |  |
| A7 | Legacy unbound store | `auth_user_id is null`, old registered row | Attempt sign in/signup | Fails safely with actionable message; no data corruption; follows migration plan |  |  |  |
| A8 | Logout/session clear | Logged in | Logout; restart app | Session cleared; user returned to login; legacy fake tokens not accepted |  |  |  |
| E1 | Catalog entitlement allowed | Active, unexpired, registered store | Open catalog/inventory gated flow | `get_catalog_access` allows; catalog unlocks |  |  |  |
| E2 | Catalog entitlement denied | Expired/suspended/incomplete store | Open catalog | Server denies; app fails closed; no cached unlock |  |  |  |
| E3 | Admin entitlement | Admin account | Open catalog/admin flows | Admin gets lifetime/admin access as intended |  |  |  |
| R1 | RLS store isolation - read | Store A and Store B with JWTs | Using Store A session, attempt to fetch Store B stock/invoices/items/expenses | Denied/empty per RLS; no cross-store data |  |  |  |
| R2 | RLS store isolation - write | Store A and Store B | Attempt insert/update/delete Store B rows with Store A JWT | Write denied by RLS |  |  |  |
| R3 | Merchants table access | Store user JWT | Read own merchant row; attempt other merchant rows | Own row readable; others denied except admin |  |  |  |
| R4 | Catalog/company read rules | Auth/anon as designed | Read `catalog_items` and `company_catalog` | `catalog_items` readable by authenticated; `company_catalog` readable by anon/auth active rows; no unauthorized writes |  |  |  |
| S1 | Stock overlay sync | Logged-in store with catalog item | Add/edit batch/stock | Row queued/synced to `store_stock` with JWT; `store_id/catalog_id/expiry YYYY-MM` correct |  |  |  |
| S2 | Pull/restore stock | Cloud has store_stock row | Fresh install/login or restore flow | Local batch overlay restored; no custom medicine created from missing catalog row |  |  |  |
| S3 | Invoice sync | Create POS invoice | Complete sale | Invoice/items synced to cloud tables with JWT; totals/GST correct |  |  |  |
| S4 | Expense sync/delete | Create/delete expense | Perform operations | Cloud expense row inserted/deleted; local state consistent |  |  |  |
| S5 | Pending sync flush | Offline then online | Create changes offline, reconnect | `flushPendingSync`/worker sends queued rows with JWT; no anon-key RLS failure |  |  |  |
| S6 | Top medicines/report data | Existing cloud sales | Open report/dashboard metric | Data loads for own store only |  |  |  |
| P1 | Security question fetch | Registered store | Forgot password flow, enter Store ID | Question returned via RPC; no plaintext answer exposed |  |  |  |
| P2 | Security question reset | Registered store with hash set | Provide correct answer + new password | `verify_and_reset_password` succeeds; Auth password updated; old session cleared; sign-in works with new password |  |  |  |
| P3 | Wrong security answer | Registered store | Provide wrong answer repeatedly | Rejected; lockout/attempt behavior as designed; no password change |  |  |  |
| P4 | Security question update | Logged-in store | Update question/answer in app | RPC/fallback updates hashed answer; limit 3/month enforced |  |  |  |
| D1 | Admin grant subscription | Admin JWT | Grant days to store | `admin_grant_subscription` updates plan/expiry; store sees active access |  |  |  |
| D2 | Admin suspend/restore | Admin JWT | Suspend then restore store | `admin_set_subscription_state` works; entitlement reflects state |  |  |  |
| D3 | Admin list merchants | Admin JWT | Open admin dashboard | `getAllSubscriptions` returns merchant list via JWT read |  |  |  |
| M1 | Legacy migration - bound store | Migrated legacy store | Sign in and perform sync/catalog action | Works same as new store; data preserved |  |  |  |
| M2 | Legacy migration - pending store | Pending admin-created store | Claim via app | Binds auth_user_id; becomes usable |  |  |  |
| X1 | No-Gmail UX | Store has no email | End-to-end signup/login/reset | No email inbox required; internal `@btm.app` never shown as requirement |  |  |  |
| X2 | Expiry format sanity | App v13 + SQL applied | Create/edit batch with MM/YYYY; sync | Stored `YYYY-MM`, displayed `MM/YYYY`, cloud accepts format |  |  |  |

## Evidence to capture

- Screenshot/recording of key flows.
- Supabase Auth user row for test store (email, confirmation state, created time) - no secrets.
- SQL query outputs for RLS/policy checks and migration counts.
- App logs for failed RPC/sync (`Supabase`, `SupabaseSync`, `CompanyCatalog`).
- Test result XML: `app/build/test-results/testDebugUnitTest/*.xml`.

## Exit criteria

- [ ] All P0 tests pass: A2-A5, E1-E2, R1-R3, S1-S5, P1-P2, X1.
- [ ] No cross-store data access observed.
- [ ] Legacy merchant migration path validated for at least one real legacy row in staging.
- [ ] Rollback plan reviewed and backup confirmed.