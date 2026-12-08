# BTM pharmacy starter catalog — sources and licence

## Shipped data

- File: `app/src/main/assets/medicine_catalog.json`
- Schema: `catalog.schema.json` v2 (19 locked fields)
- Manifest with exact commit, SHA-256 checksums and counts: `catalog_manifest.json`
- Internal review ledger: `medicine_catalog_source.csv`
- Generator: `generate_medicine_catalog.py`

This catalog is a **reference starter list** for an Indian pharmacy. It is not a
price list, not a prescription authority and not a substitute for the
pharmacist's check of the physical strip.

Every generated row emits:

- `catalog_id`: first 16 uppercase hex characters of `sha256(name|company|unit)`
- `stockQuantity: 0`, `stockQuantityUnit: "pills"`
- `purchasePrice: 0`, `mrp: 0`
- `batchNumber: "CATALOG"`
- `expiryDate: "2099-12"` (month/year only, displayed in the app as `12/2099`)
- `isDivisible: false`
- a deterministic `BTM-` barcode derived from `name|company|unit|CATALOG`

## Primary source

- Repository: [junioralive/Indian-Medicine-Dataset](https://github.com/junioralive/Indian-Medicine-Dataset)
- File: `DATA/indian_medicine_data.csv`
- Pinned commit: `45c86f98e5216d6302a8ce98d80bdac28b959219`
- Licence: **MIT**
- Full licence: [LICENSE](https://github.com/junioralive/Indian-Medicine-Dataset/blob/main/LICENSE)

### MIT licence notice

```text
MIT License

Copyright (c) 2024 JuniorAlive

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Changes made by this project

1. Source prices were deliberately dropped. `purchasePrice` and `mrp` are `0`.
2. Discontinued rows (`Is_discontinued = TRUE`) were removed.
3. Only common retail dosage forms with readable pack labels were kept.
4. Pack labels were normalized into BTM units such as `Strip (10 pills)`,
   `Bottle (100 ml)`, `Vial (2 ml)`, `Tube (20 g)` and `Sachet (5)`.
5. `short_composition1` and `short_composition2` were joined into `genericName`.
6. Conservative Rx hints were applied from active-ingredient keywords. The
   exact legal schedule is **not** asserted; `scheduleType` stays `General`
   unless a pharmacist-approved override is added later.
7. A stable `catalog_id` was added from `name|company|unit` and the file was
   deduplicated on that triple, so all 3000 rows are distinct identities.
8. Zero stock, placeholder expiry, `CATALOG` batch and deterministic barcodes
   were added. The catalog is immutable and bundled in the APK; it is never
   uploaded. Per-store MRP/batch/expiry/quantity are stored as a separate
   overlay keyed by store and `catalog_id`.

## What this catalog does not contain

- No MRP or purchase rate. The shopkeeper confirms MRP from the physical strip.
- No batch number or real expiry from the source.
- No claim of NPPA schedule accuracy.
- No automatic sale, automatic stock creation or cloud upload.
- No Jan Aushadhi substitution advice.
- No source code or exclusive ownership transfer.

## Safety framing in the app

The Settings action is explicit: **Load Starter Catalog**. It never auto-runs.
After import, Inventory shows zero stock and the first-sale shelf popup asks for
the real count. The UI tells the user to verify MRP, batch, expiry and schedule
before billing.

Pharmacist review is still required before treating this as an approved
medicine list. The manifest records that review state as
`pharmacistReviewRequired: true`.
