# BTM — Medical Store Inventory, POS Billing, PDF/MD Receipts & AMR Compliance

**BTM** is a modern, offline-first Android pharmacy management application designed specifically for retail medical stores, chemists, and pharmacies. It provides complete inventory management, fast POS billing with native **PDF & Markdown (.md)** receipt exports, batch expiry tracking, and an **AMR (Antimicrobial Resistance) & Schedule H/H1 Prescription Compliance Module**.

---

## 🎯 Primary App Objectives

1. **Fast POS Billing & Digital Receipts (PDF & MD)**:
   - Perform rapid point-of-sale checkout with camera barcode scanning, discount management, GST tax options, and payment modes (Cash, UPI, Credit / Udhar).
   - Generates native **PDF** and **Markdown (.md)** digital receipts saved directly to device storage, supporting 1-tap PDF printing, viewing, and file sharing without relying on external messaging apps.

2. **Antimicrobial Resistance (AMR) & Schedule H1 Compliance**:
   - Track prescription-required medicines (Schedule H, Schedule H1, Antibiotics, Narcotics).
   - Record Prescribing Doctor Name & Doctor Registration # during checkout.
   - Maintain a dedicated **Drug Inspector Schedule H1 Audit Register** in Reports with 1-tap export for government drug inspector inspections.

3. **Smart Inventory & Stock Unit Management**:
   - Manage stock across all medical item types:
     - **Loose Pills**: Stock counted in pills.
     - **Strips**: Configurable pills per strip (e.g., 4, 6, 10, 15 pills per strip) with automatic total pill count calculation.
     - **Syrups (x ml)**: Fixed bottle size in ml (e.g. 100 ml), stock counted in bottles with automatic total volume calculation (`Stock: 5 bottles (500 ml total)`).
     - **Injections (x ml)**: Configurable container (**Vial**, **Ampoule**, **Bottle**, **Pack**) and volume size (e.g., 2 ml per Vial), stock counted in vials/ampoules (`Stock: 20 vials (40 ml total)`).
   - Real-time batch expiry warnings (Expiring Soon < 60 days, Expired).
   - Auto-generated 1-tap Wholesale Supplier Order Lists.
   - Printable QR / Barcode shop label stickers for fast POS scanning.

4. **Offline-First & Account Data Isolation**:
   - Powered by an on-device **Room SQLite Database** core. Works 100% offline without requiring internet.
   - Each account email/store gets its own isolated local SQLite database (`btm_tracker_<hash>.db`), ensuring complete privacy.

5. **Financial Reports & Expense Tracking**:
   - Real-time gross profit summary: `Total Sales Revenue - Cost of Goods Sold - Store Expenses = Net Profit`.
   - Log store operating expenses (Rent, Staff Salaries, Power, Misc).

---

## 📱 Key Features & Modules

### 🛒 Point of Sale (POS) Billing
- Camera Live Barcode Scanner to quickly add items to the bill cart.
- Customer Name & Phone number input for credit / Udhar ledger tracking.
- Doctor Name & Doctor Reg # inputs for Schedule H / H1 prescription compliance.
- 12% GST Tax toggle & customizable percentage discount.
- **Native PDF & MD File Generation**: Exports `.pdf` and `.md` receipt files with 1-tap PDF Viewer opening, printing, and file sharing.

### 📦 Inventory & Stock Control
- Item categories, manufacturer/company tags, rack locations, and barcode strings.
- Container type selection (**Vial**, **Ampoule**, **Bottle**, **Pack**, **Strip**, **Pill**).
- 1-Tap Quick Restock (`+1`, `+5`, `+10` units for bottles/strips/vials; `+10`, `+50` for pills).
- Automatic volume label inclusion in medicine titles (e.g., `Cough Syrup (100 ml)` or `Paracetamol Injection (2 ml)`).
- Printable QR/Barcode Label Stickers generated for any product.

### 🧬 Custom medicines (outside the bundled 3,000-item catalog)
- **Inventory → Add Item** now works for medicines missing from the bundled master.
- Catalog-first: if the name/company/pack already exists in the 3,000-item catalog, that catalog row is reused.
- Otherwise a deterministic per-store `custom_catalog_items` row is created (`sha256(name|company|unit)[:16]`) and synced only to that store.
- Optional batch fields save batch/expiry/cost/MRP with `stocked = false`; quantity is never invented and unstocked batches never raise low-stock alerts.
- One-time Supabase setup: run `supabase_custom_catalog_items.sql` in the SQL editor. It creates the table, RLS, and the `store_stock.stocked` column.

### 📜 AMR & Schedule H1 Compliance
- Flags restricted antibiotics and Schedule H/H1 items with inline **🔴 Rx Required** badges.
- Captures Doctor Reg # and Rx info during POS billing.
- Dedicated **Schedule H1 Register** tab in Reports for Drug Inspector audits with 1-tap Markdown/Text export.

### 🔐 Auth & Password Reset
- Supabase-backed store account sign-in and sign-up.
- Prominent **"Forgot Password?"** button with email recovery links via Supabase Auth.
- 1-Tap Direct WhatsApp Support link (+91 6375860394) for instant admin password reset assistance.

---

## 🛠️ How It Works (App Workflow)

```
[ Store Registration / Login ] ──► [ Account-Isolated Local SQLite DB ]
                                                 │
        ┌────────────────────────────────────────┼────────────────────────────────────────┐
        ▼                                        ▼                                        ▼
[ Inventory Management ]                 [ POS Billing Checkout ]                  [ Reports & Compliance ]
 ├── Create Pill / Strip / Liquid         ├── Live Barcode Scan                    ├── Profit & Revenue
 ├── Set Container & Size (ml)            ├── Customer & Doctor Reg #              ├── Log Store Expenses
 ├── Quick Restock (+1, +5, +10)           ├── Complete Sale                        └── Schedule H1 Audit
 └── Print QR Label Stickers              └── Export PDF & MD Receipt File             Register Export
```

---

## 💻 Tech Stack & Architecture

- **UI Framework:** Jetpack Compose (Material3)
- **Database:** Android Room SQLite Core (`AppDatabase` v7)
- **Architecture:** MVVM + Single Repository Pattern (`MedicalRepository`)
- **PDF Generation:** Native Android `PdfDocument` API
- **File Sharing:** Android `FileProvider` (`content://com.btm.app.fileprovider`)
- **Authentication:** Supabase Auth (`SupabaseManager`)
- **Barcode Scanning:** Google ML Kit Barcode Scanning + CameraX

---

## 🏗️ Project Structure Layout

```text
app/src/main/java/com/btm/app/
├── MainActivity.kt               # Router & Compose Host
├── BtmApp.kt                     # Application Context & Multi-Account DB Switcher
├── data/                         # Room Entities, DAOs, Database & Supabase Auth
│   ├── MedicineEntity.kt         # Medicine & Rx Compliance Schema
│   ├── BatchEntity.kt            # Batch Number, Expiry, Cost & Selling Price
│   ├── SalesInvoiceEntity.kt     # Invoice & Doctor Reg # Schema
│   ├── MedicalRepository.kt      # Unified Data Access Repository
│   ├── AppDatabase.kt            # Room Database Core (v7)
│   └── SupabaseManager.kt        # Auth, Subscriptions & Reset Controller
├── ui/                           # Jetpack Compose UI Layer
│   ├── components/               # Scanner Modal, Label Stickers, Summary Cards
│   └── screens/                  # Inventory, POS Billing, Reports, Login, Settings
└── util/                         # Business & File Helpers
    ├── StockUtils.kt             # Unit Formatting, Bottle Volume & Title Helpers
    ├── ReceiptExporter.kt        # Native PDF & Markdown (.md) Exporter & File Sharing
    ├── BackupHelper.kt           # JSON Backup & Restore
    └── NotificationHelper.kt     # Alarm & Expiry Reminder Notifier
```

---

## 🛠️ Build & Run Instructions

1. Open the project folder in **Android Studio Ladybug (2024.2+)** or newer.
2. Let Gradle synchronize dependencies (`./gradlew sync`).
3. Run debug unit tests:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
4. Build debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
5. Output APK path: `app/build/outputs/apk/debug/app-debug.apk`

---

## 📄 License

Distributed under the MIT License. Free for medical store distribution and independent pharmacy usage.
