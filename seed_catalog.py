import json, os, sys, urllib.request, urllib.error

SUPABASE_URL = os.environ.get("SUPABASE_URL", "https://chsgqzumyywisrypaucq.supabase.co")
KEY = os.environ["SUPABASE_SERVICE_ROLE_KEY"]
PATH = "app/src/main/assets/medicine_catalog.json"
BATCH = 400

def row(i):
    return {
        "catalog_id": i["catalog_id"],
        "name": i["name"],
        "generic_name": i.get("genericName") or "",
        "company": i.get("company") or "",
        "unit": i["unit"],
        "category": i.get("category") or "Medicine",
        "barcode": i["barcode"],
        "batch_number": i.get("batchNumber") or "CATALOG",
        "expiry_date": i.get("expiryDate") or "2099-12",
        "purchase_price": i.get("purchasePrice") or 0,
        "mrp": i.get("mrp") or 0,
        "stock_quantity": 0,
        "stock_quantity_unit": "pills",
        "pills_per_strip": max(1, int(i.get("pillsPerStrip") or 1)),
        "strips_per_box": i.get("stripsPerBox"),
        "is_divisible": bool(i.get("isDivisible")),
        "is_prescription_required": bool(i.get("isPrescriptionRequired")),
        "schedule_type": i.get("scheduleType") or "General",
        "pack_format_raw": i.get("packFormatRaw") or "",
        "source_license": "MIT",
    }

data = json.load(open(PATH, encoding="utf-8"))
items = data["items"]
print("schemaVersion:", data.get("schemaVersion"), "items:", len(items))
assert data.get("schemaVersion") == 2

for start in range(0, len(items), BATCH):
    chunk = [row(x) for x in items[start:start + BATCH]]
    req = urllib.request.Request(
        f"{SUPABASE_URL}/rest/v1/catalog_items?on_conflict=catalog_id",
        data=json.dumps(chunk).encode("utf-8"),
        headers={
            "apikey": KEY,
            "Authorization": f"Bearer {KEY}",
            "Content-Type": "application/json",
            "Prefer": "resolution=merge-duplicates,return=minimal",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            print(f"{start + len(chunk)}/{len(items)} -> HTTP {r.status}")
    except urllib.error.HTTPError as e:
        print("FAILED at row", start)
        print(e.read().decode("utf-8", "replace"))
        sys.exit(1)

print("Seed complete.")