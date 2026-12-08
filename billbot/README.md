# Bill Bot

Offline invoice → JSON extractor with a Telegram front-end.

Send invoice photos (or image files) to the bot. It runs OCR locally, parses
each medicine line, matches the 3000-item catalog, and returns:

- `bill_XXX.json` — one file per invoice
- `medicine_master.json` — all items merged across bills

Every item contains **immutable** data only:

```json
{
  "name": "DOLO 650",
  "company": "MICRO LABS",
  "unit": "STRIP",
  "batch": "DL2345",
  "expiry": "2027-12",
  "mrp": 30.0,
  "cost": 21.5,
  "quantity": null,
  "stocked": false,
  "lookup_key": "DOLO 650|MICRO LABS|STRIP",
  "match": "catalog",
  "catalog_id": "D9A837899593DB13"
}
```

`quantity` is always `null` and `stocked` is `false`. No stock is created on
import. Fill quantity later when a customer asks.

---

## Setup

```powershell
cd billbot
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

Create `.env` from `.env.example` and add your bot token:

```text
TELEGRAM_BOT_TOKEN=123456:ABC...
```

Get the token from [@BotFather](https://t.me/BotFather) (`/newbot`).

---

## Run the Telegram bot

```powershell
cd billbot
.\.venv\Scripts\python.exe run.py
```

Then open the bot in Telegram:

| Command | Action |
|---|---|
| send photo/file | OCR + parse + JSON |
| `/stats` | item counts |
| `/export` or `/json` | send `medicine_master.json` |
| `/debug` | send last bill's OCR/row/price debug JSON |
| `/reset` | clear this chat's data |
| `/help` | help text |

Data per chat is stored in `billbot/data/chats/<chat_id>/`:

```text
Output_JSON/
  bill_001.json
  bill_002.json
  medicine_master.json
debug/
  bill_001.debug.json
  bill_002.debug.json
debug_rows.json  latest debug dump (same as /debug)
incoming/        original downloads
counter.json     bill numbering
ledger.json      processed file hashes
```

`debug_rows.json` contains every OCR word with `(x, y)`, grouped rows,
detected header columns and their tight bands, per-number price band decisions,
and why rows were dropped. Each row's price entry also has a `candidates` map
(`batch_band`, `free_band`, `rate_band`, `mrp_band`, `amount_band`) plus a
`reasons` list showing why a number was rejected. The top level records
`skew_slope`, `deskew_applied`, `line_height_median`, `row_y_threshold`,
`raw_row_groups` and `row_groups_after_split` so row-merging problems can be
seen before any filtering. Use it to diagnose missing rows, missing batches, or
wrong prices.

Process state lives on the machine running the bot, not on Telegram.

---

## Run without Telegram (folder mode)

Useful for the 324-image corpus:

```powershell
.\.venv\Scripts\python.exe -m billbot.cli --folder ..\wholesaler_invoices --out ..\Output_JSON
```

Single image:

```powershell
.\.venv\Scripts\python.exe -m billbot.cli --image ..\input_bills\IMG_20261119_140710.jpg
```

The CLI writes into `billbot/data/chats/cli/`. `--out` copies the JSON to a
folder you choose.

---

## Pipeline

```text
image
  → rotation detection (0/90/180/270)
  → deskew (table lines)
  → quality gate (min side, Laplacian blur)
  → RapidOCR (offline ONNX, text + boxes)
  → skew estimation + deskewed row grouping (median line height)
  → inline left-block parsing: [SR] [HSN] [COMP] [ITEM NAME]
  → header aliases + merged multi-line headers + strict column bands
  → catalog match (exact canonical → fuzzy → custom)
  → validation
  → bill_XXX.json + medicine_master.json + debug_rows.json
```

Prices are only accepted when the number is inside that column's tight band and
on the product-name baseline. Numbers are classified in priority order: Batch
first, then Free, then Rate/MRP. Free quantities, GST percentages (3/4/5/12/18
etc.), discount values, and values `<= 1.0` can never become Rate/Cost. If cost
or MRP is not confidently readable, it stays `0` and the row is marked
`needs_review` instead of borrowing a neighbouring number. A readable medicine
row is kept even when some fields are missing.

Matching is **catalog-first**:

1. exact canonical `name|company|unit`
2. fuzzy name + unit + company
3. custom item (new `catalog_id`)
4. if anything is missing → `needs_review: true`

Fuzzy matching is what merges a bill's `DOLO 650 / MICRO LABS / STRIP` with the
catalog's `Dolo 650 Tablet / Micro Labs Ltd / Strip (15 pills)` instead of
creating a duplicate.

---

## Duplicate rules

- Same image (SHA-256) → skipped by the ledger.
- Same `(catalog_id, batch, expiry)` → merged in the master, never duplicated.
- Rows with a missing batch or expiry include their full row signature in the
  key, so two medicines are never collapsed just because both fields are blank.
- Quantity is **never** part of identity.

---

## Notes / limits

- Works offline; no image leaves the machine except through Telegram.
- Telegram bot download limit is 20 MB per file.
- Handwritten or very blurry bills will be flagged `needs_review`.
- A readable medicine name is kept with `needs_review` even if price/batch are
  missing; unpriced boilerplate rows are still dropped.
- If a medicine name was printed on the header OCR line, it is reused once and
  flagged `name_from_header`.
- If `company` is not printed on the bill, it stays empty unless the catalog
  match fills it. Values are never invented.

---

## Files

```text
billbot/
  run.py                 Telegram entry point
  billbot/
    bot.py               Telegram handlers
    cli.py               folder / single-image CLI
    pipeline.py          image → JSON orchestration
    orient.py            rotation + deskew
    quality.py           blur / resolution gate
    ocr.py               RapidOCR wrapper
    parser.py            rows, headers, columns, fields
    catalog.py           bundled 3000-item catalog + fuzzy match
    normalize.py         canonical lookup keys
    validate.py          field rules
    storage.py           per-chat JSON store
    models.py            dataclasses
    config.py            env + settings
```
