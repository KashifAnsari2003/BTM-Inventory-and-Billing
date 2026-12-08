#!/usr/bin/env python3
"""
BTM Pharmacy - Indian medicine starter catalog generator.

Converts the MIT-licensed junioralive/Indian-Medicine-Dataset CSV into the
app's locked catalog.schema.json v2 shape. The generated file is an immutable
reference dictionary only: every row has a stable catalog_id derived from
name|company|unit, zero stock, zero prices, a placeholder expiry and a
deterministic BTM barcode. Nothing is uploaded to the cloud; per-store stock
is an overlay keyed by catalog_id. The shopkeeper confirms MRP/batch/expiry.

Usage:
  python generate_medicine_catalog.py --source path/to/indian_medicine_data.csv
  python generate_medicine_catalog.py            # downloads the pinned source
  python generate_medicine_catalog.py --target 2500

No third-party packages are installed automatically. Standard library only.
"""

import argparse
import csv
import datetime as dt
import hashlib
import json
import os
import re
import ssl
import sys
import tempfile
import urllib.request

PROJECT_DIR = os.path.dirname(os.path.abspath(__file__))

SOURCE_REPO = "junioralive/Indian-Medicine-Dataset"
SOURCE_COMMIT = "45c86f98e5216d6302a8ce98d80bdac28b959219"
SOURCE_URL = (
    "https://raw.githubusercontent.com/%s/%s/DATA/indian_medicine_data.csv"
    % (SOURCE_REPO, SOURCE_COMMIT)
)
SOURCE_LICENSE = "MIT"
SOURCE_LICENSE_URL = "https://github.com/%s/blob/main/LICENSE" % SOURCE_REPO

DEFAULT_SOURCE = os.path.join(PROJECT_DIR, "indian_medicine_data.csv")
DEFAULT_OUTPUT = os.path.join(PROJECT_DIR, "app", "src", "main", "assets", "medicine_catalog.json")
DEFAULT_MANIFEST = os.path.join(PROJECT_DIR, "catalog_manifest.json")
DEFAULT_SOURCE_LEDGER = os.path.join(PROJECT_DIR, "medicine_catalog_source.csv")
SCHEMA_FILE = os.path.join(PROJECT_DIR, "catalog.schema.json")

CATALOG_SCHEMA_VERSION = 2
CATALOG_ITEM_FIELDS = {
    "catalog_id", "name", "genericName", "company", "unit", "category",
    "barcode", "batchNumber", "expiryDate", "purchasePrice", "mrp",
    "stockQuantity", "stockQuantityUnit", "pillsPerStrip", "stripsPerBox",
    "isDivisible", "isPrescriptionRequired", "scheduleType", "packFormatRaw",
}
CATALOG_ID_LENGTH = 16

BATCH_NUMBER = "CATALOG"
PLACEHOLDER_EXPIRY = "2099-12"
DEFAULT_TARGET = 3000
DEFAULT_MIN_ITEMS = 2000
STRIP_QUOTA_RATIO = 0.80

ALLOWED_SCHEDULES = {
    "", "General", "Schedule H", "Schedule H1", "Schedule G", "Narcotic",
    "Schedule H1|Schedule H", "Schedule H|Schedule H1", "Schedule H|Schedule G",
    "Schedule G|Schedule H", "Schedule H1|Schedule G", "Schedule G|Schedule H1",
    "Schedule H|Narcotic", "Narcotic|Schedule H",
}

COMMON_FORM_WORDS = (
    "tablet", "capsule", "caplet", "syrup", "suspension", "drops", "drop",
    "ointment", "gel", "cream", "powder", "granule", "sachet", "inhaler",
    "rotacap", "respule", "spray", "injection", "vial", "ampoule", "bottle",
    "tube", "lotion", "shampoo", "soap", "patch", "kit", "suppository",
    "pessary", "linctus", "mouthwash", "gargle",
)

SKIP_NAME_WORDS = (
    "vaccine", "implant", "intravitreal", "oncology", "antivenom",
    "immunoglobulin", "blood group", "test kit",
)

# Conservative Rx hints. The exact legal schedule is deliberately NOT asserted;
# scheduleType stays General unless a pharmacist-approved override is added.
RX_HINTS = (
    "amoxycillin", "amoxicillin", "ampicillin", "amoxyclav", "azithromycin",
    "clarithromycin", "erythromycin", "cephalexin", "cefixime", "cefpodoxime",
    "ceftriaxone", "ceftazidime", "cefoperazone", "cefuroxime", "ciprofloxacin",
    "ofloxacin", "levofloxacin", "norfloxacin", "moxifloxacin", "tetracycline",
    "doxycycline", "minocycline", "gentamicin", "neomycin", "metronidazole",
    "tinidazole", "ornidazole", "clindamycin", "linezolid", "meropenem",
    "imipenem", "piperacillin", "vancomycin", "cotrimoxazole",
    "sulfamethoxazole", "trimethoprim", "rifampicin", "rifampin", "isoniazid",
    "pyrazinamide", "ethambutol", "prednisolone", "dexamethasone",
    "betamethasone", "hydrocortisone", "triamcinolone", "methylprednisolone",
    "metformin", "glimepiride", "glipizide", "gliclazide", "pioglitazone",
    "insulin", "dapagliflozin", "empagliflozin", "vildagliptin", "sitagliptin",
    "teneligliptin", "amlodipine", "telmisartan", "losartan", "valsartan",
    "ramipril", "enalapril", "atenolol", "metoprolol", "propranolol",
    "hydrochlorothiazide", "chlorthalidone", "atorvastatin", "rosuvastatin",
    "simvastatin", "clopidogrel", "warfarin", "rivaroxaban", "apixaban",
    "enoxaparin", "omeprazole", "pantoprazole", "rabeprazole", "esomeprazole",
    "lansoprazole", "diazepam", "alprazolam", "lorazepam", "clonazepam",
    "escitalopram", "sertraline", "fluoxetine", "olanzapine", "risperidone",
    "quetiapine", "haloperidol", "levothyroxine", "thyroxine", "testosterone",
    "estradiol", "progesterone", "salbutamol", "formoterol", "budesonide",
    "tiotropium", "montelukast",
)

COMPANY_STOP_WORDS = (
    "ltd", "limited", "pvt", "private", "pharmaceuticals", "pharma",
    "laboratories", "labs", "industries", "company", "co", "inc",
)

# High-frequency Indian pharmacy brands. These are pulled to the front before
# the quota fill so a typical shop sees familiar names without scrolling
# through thousands of rare brands.
PRIORITY_BRAND_PATTERNS = (
    "Dolo 650 Tablet", "Crocin Advance Tablet", "Calpol 500mg Tablet",
    "Pan 40 Tablet", "Nexpro 40 Tablet", "Cetzine Tablet", "Cetzine Syrup",
    "Alerid Tablet", "Alerid Syrup", "Montek LC Tablet",
    "Montair LC Kid Tablet DT", "Azithral 500 Tablet", "Azee 500 Tablet",
    "Augmentin 625 Duo Tablet", "Amoxyclav 625 Tablet", "Ascoril LS Syrup",
    "Ascoril D Plus Syrup Sugar Free", "Grilinctus Syrup",
    "Volini DUO 650mg Tablet SR", "Avil 25 Tablet", "Allegra 120mg Tablet",
    "Aciloc 150 Tablet", "Atarax 25mg Tablet",
)


def parse_args(argv=None):
    parser = argparse.ArgumentParser(
        description="Build the BTM Indian pharmacy starter catalog from the pinned MIT source."
    )
    parser.add_argument(
        "--source", default=None,
        help="Local source CSV. If omitted, the pinned GitHub commit is downloaded."
    )
    parser.add_argument(
        "--output", default=DEFAULT_OUTPUT,
        help="Generated app catalog JSON (default: app/src/main/assets/medicine_catalog.json)."
    )
    parser.add_argument(
        "--manifest", default=DEFAULT_MANIFEST,
        help="Provenance/checksum manifest (default: catalog_manifest.json)."
    )
    parser.add_argument(
        "--source-ledger", default=DEFAULT_SOURCE_LEDGER,
        help="Internal review ledger CSV (default: medicine_catalog_source.csv)."
    )
    parser.add_argument(
        "--schema", default=SCHEMA_FILE,
        help="Locked catalog schema (default: catalog.schema.json)."
    )
    parser.add_argument(
        "--target", type=int, default=DEFAULT_TARGET,
        help="Number of medicines to emit (default: 3000)."
    )
    parser.add_argument(
        "--min-items", type=int, default=DEFAULT_MIN_ITEMS,
        help="Fail if fewer than this many rows are produced (default: 2000)."
    )
    parser.add_argument(
        "--strip-ratio", type=float, default=STRIP_QUOTA_RATIO,
        help="Target share of strip products (default: 0.80)."
    )
    return parser.parse_args(argv)


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sha256_text(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def download_source(url, destination):
    print("Downloading pinned source: %s" % url)
    context = ssl.create_default_context()
    with urllib.request.urlopen(url, context=context, timeout=180) as response:
        payload = response.read()
    with open(destination, "wb") as handle:
        handle.write(payload)
    return destination


def clean_text(value):
    if value is None:
        return ""
    text = str(value).replace("\u00a0", " ")
    return re.sub(r"\s+", " ", text).strip()


def clean_generic(value):
    text = clean_text(value)
    text = text.replace("( ", "(").replace(" )", ")")
    text = re.sub(r"\s+", " ", text)
    return text


def combine_composition(first, second):
    parts = [clean_generic(first), clean_generic(second)]
    parts = [part for part in parts if part]
    return " + ".join(parts)


def normalize_company_key(company):
    text = clean_text(company).lower()
    text = re.sub(r"[^a-z0-9]+", " ", text)
    words = [word for word in text.split() if word not in COMPANY_STOP_WORDS]
    return " ".join(words)


def normalize_name_key(name):
    text = clean_text(name).lower()
    return re.sub(r"[^a-z0-9]+", "", text)


def catalog_id_for(name, company, unit):
    """Stable identity of an immutable catalog row: sha256(name|company|unit) prefix."""
    raw = "%s|%s|%s" % (name, company, unit)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:CATALOG_ID_LENGTH].upper()


def barcode_for(name, company, unit):
    raw = "%s|%s|%s|%s" % (name, company, unit, BATCH_NUMBER)
    return "BTM-" + hashlib.sha256(raw.encode("utf-8")).hexdigest()[:12].upper()


def parse_pack(pack_label, name):
    """Return (unit, pills_per_strip, is_strip, confidence)."""
    raw = clean_text(pack_label)
    lower = raw.lower()
    name_lower = clean_text(name).lower()

    count_match = re.search(
        r"\b(\d{1,3})\s*(?:tablets?|tabs?|capsules?|caps?|pills?|pieces?|units?|lozenges?)\b",
        lower,
    )
    count = int(count_match.group(1)) if count_match else None
    ml_match = re.search(r"\b(\d{1,4}(?:\.\d+)?)\s*ml\b", lower)
    ml = ml_match.group(1) if ml_match else None
    gm_match = re.search(r"\b(\d{1,4}(?:\.\d+)?)\s*(?:gm|g|grams?)\b", lower)
    gm = gm_match.group(1) if gm_match else None

    if "strip" in lower or "blister" in lower or "strip" in name_lower:
        pills = count if count and 1 <= count <= 100 else 10
        confidence = "high" if count else "medium"
        noun = "pill" if pills == 1 else "pills"
        return "Strip (%d %s)" % (pills, noun), pills, True, confidence

    if "ampoule" in lower or " amp" in name_lower:
        unit = "Ampoule (%s ml)" % ml if ml else "Ampoule"
        return unit, 1, False, "high" if ml else "medium"

    if "vial" in lower or "injection" in lower or "injectable" in lower:
        unit = "Vial (%s ml)" % ml if ml else "Vial"
        return unit, 1, False, "high" if ml else "medium"

    if "bottle" in lower or "drops" in name_lower or "syrup" in name_lower or ml:
        unit = "Bottle (%s ml)" % ml if ml else "Bottle"
        return unit, 1, False, "high" if ml else "medium"

    if "tube" in lower or any(word in name_lower for word in ("ointment", "gel", "cream")):
        unit = "Tube (%s g)" % gm if gm else "Tube"
        return unit, 1, False, "high" if gm else "medium"

    if "sachet" in lower or "granule" in lower or "powder" in lower or "dusting" in name_lower:
        unit = "Sachet (%s)" % gm if gm else "Sachet"
        return unit, 1, False, "high" if gm else "medium"

    if "inhaler" in lower or "rotacap" in lower or "respule" in lower or "spray" in lower:
        unit = "Pack (%s)" % count if count and 1 <= count <= 200 else "Pack"
        return unit, 1, False, "high" if count else "medium"

    if "patch" in lower or "kit" in lower or "suppository" in lower or "pessary" in lower:
        unit = "Pack (%s)" % count if count and 1 <= count <= 200 else "Pack"
        return unit, 1, False, "medium"

    if count and 1 <= count <= 200:
        return "Pack (%d)" % count, 1, False, "medium"

    return "Pack", 1, False, "low"


def has_common_form(name, pack_label):
    haystack = ("%s %s" % (name, pack_label)).lower()
    return any(word in haystack for word in COMMON_FORM_WORDS)


def should_skip_name(name):
    lower = clean_text(name).lower()
    return any(word in lower for word in SKIP_NAME_WORDS)


def is_rx_hint(generic, name):
    haystack = ("%s %s" % (generic, name)).lower()
    return any(hint in haystack for hint in RX_HINTS)


def read_candidates(source_path):
    candidates = []
    seen_keys = set()
    with open(source_path, "r", encoding="utf-8-sig", errors="replace", newline="") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames is None:
            raise ValueError("Source CSV has no header row")

        wanted = {
            "id", "name", "price(₹)", "price", "Is_discontinued",
            "manufacturer_name", "type", "pack_size_label",
            "short_composition1", "short_composition2",
        }
        missing = wanted.difference(reader.fieldnames)
        if "id" in missing or "name" in missing or "Is_discontinued" in missing:
            raise ValueError("Source CSV is missing required columns: %s" % sorted(missing))

        for row in reader:
            name = clean_text(row.get("name"))
            company = clean_text(row.get("manufacturer_name"))
            pack_raw = clean_text(row.get("pack_size_label"))
            if not name or not company or not pack_raw:
                continue
            if clean_text(row.get("Is_discontinued")).upper() == "TRUE":
                continue
            if not has_common_form(name, pack_raw) or should_skip_name(name):
                continue

            unit, pills, is_strip, confidence = parse_pack(pack_raw, name)
            if confidence == "low":
                continue

            generic = combine_composition(
                row.get("short_composition1"), row.get("short_composition2")
            )
            dedupe_key = (
                normalize_name_key(name),
                normalize_company_key(company),
                normalize_name_key(unit),
            )
            if not dedupe_key[0] or dedupe_key in seen_keys:
                continue
            seen_keys.add(dedupe_key)

            try:
                source_id = int(str(row.get("id") or "0").strip())
            except ValueError:
                source_id = 0

            candidates.append({
                "sourceId": source_id,
                "name": name,
                "company": company,
                "genericName": generic,
                "unit": unit,
                "pillsPerStrip": pills,
                "isStrip": is_strip,
                "packFormatRaw": pack_raw,
                "confidence": confidence,
                "isPrescriptionRequired": is_rx_hint(generic, name),
                "scheduleType": "General",
                "reviewStatus": "public_mit_auto",
            })
    return candidates


def select_candidates(candidates, target, strip_ratio):
    if target <= 0:
        return []

    selected = []
    chosen = set()
    for pattern in PRIORITY_BRAND_PATTERNS:
        if len(selected) >= target:
            break
        needle = clean_text(pattern).casefold()
        available = [item for item in candidates if id(item) not in chosen]
        match = next((item for item in available if item["name"].casefold() == needle), None)
        if match is None:
            match = next(
                (item for item in available if needle in item["name"].casefold()),
                None,
            )
        if match is not None:
            selected.append(match)
            chosen.add(id(match))

    remaining = [item for item in candidates if id(item) not in chosen]
    strip_candidates = [item for item in remaining if item["isStrip"]]
    other_candidates = [item for item in remaining if not item["isStrip"]]

    target_strips = int(round(target * strip_ratio))
    selected_strips = sum(1 for item in selected if item["isStrip"])
    strip_add = min(len(strip_candidates), max(0, target_strips - selected_strips))
    other_add = min(
        len(other_candidates),
        max(0, target - len(selected) - strip_add),
    )
    selected.extend(strip_candidates[:strip_add])
    selected.extend(other_candidates[:other_add])
    chosen.update(id(item) for item in strip_candidates[:strip_add])
    chosen.update(id(item) for item in other_candidates[:other_add])

    if len(selected) < target:
        for item in candidates:
            if len(selected) >= target:
                break
            if id(item) not in chosen:
                selected.append(item)
                chosen.add(id(item))

    selected.sort(key=lambda item: (item["name"].casefold(), item["sourceId"]))
    for rank, item in enumerate(selected, start=1):
        item["selectionRank"] = rank
        item["catalog_id"] = catalog_id_for(item["name"], item["company"], item["unit"])
    return selected


def build_catalog(selected):
    items = []
    for item in selected:
        items.append({
            "catalog_id": catalog_id_for(item["name"], item["company"], item["unit"]),
            "name": item["name"],
            "genericName": item["genericName"],
            "company": item["company"],
            "unit": item["unit"],
            "category": "Medicine",
            "barcode": barcode_for(item["name"], item["company"], item["unit"]),
            "batchNumber": BATCH_NUMBER,
            "expiryDate": PLACEHOLDER_EXPIRY,
            "purchasePrice": 0,
            "mrp": 0,
            "stockQuantity": 0,
            "stockQuantityUnit": "pills",
            "pillsPerStrip": item["pillsPerStrip"],
            "stripsPerBox": None,
            "isDivisible": False,
            "isPrescriptionRequired": item["isPrescriptionRequired"],
            "scheduleType": item["scheduleType"],
            "packFormatRaw": item["packFormatRaw"],
        })
    return {"schemaVersion": CATALOG_SCHEMA_VERSION, "items": items}


def load_schema_contract(schema_path):
    if not os.path.exists(schema_path):
        raise ValueError("Locked catalog schema is missing: %s" % schema_path)
    with open(schema_path, "r", encoding="utf-8") as handle:
        schema = json.load(handle)

    item_schema = schema.get("$defs", {}).get("catalogItem", {})
    required = set(item_schema.get("required", []))
    properties = set(item_schema.get("properties", {}))
    if required != CATALOG_ITEM_FIELDS or properties != CATALOG_ITEM_FIELDS:
        raise ValueError("catalog.schema.json fields drifted from CATALOG_ITEM_FIELDS")
    if schema.get("properties", {}).get("schemaVersion", {}).get("const") != CATALOG_SCHEMA_VERSION:
        raise ValueError("schemaVersion const must be %d" % CATALOG_SCHEMA_VERSION)

    item_props = item_schema.get("properties", {})
    if item_props.get("stockQuantity", {}).get("const") != 0:
        raise ValueError("stockQuantity const must be 0")
    if item_props.get("stockQuantityUnit", {}).get("const") != "pills":
        raise ValueError('stockQuantityUnit const must be "pills"')
    if item_props.get("category", {}).get("const") != "Medicine":
        raise ValueError('category const must be "Medicine"')
    if item_props.get("expiryDate", {}).get("pattern") != r"^\d{4}-\d{2}$":
        raise ValueError("expiryDate pattern must be YYYY-MM")
    return item_props


def validate_catalog(catalog, schema_path, min_items):
    contract = load_schema_contract(schema_path)
    if set(catalog) != {"schemaVersion", "items"}:
        raise ValueError("Catalog envelope must contain exactly schemaVersion and items")
    if catalog["schemaVersion"] != CATALOG_SCHEMA_VERSION:
        raise ValueError("Catalog schemaVersion must be %d" % CATALOG_SCHEMA_VERSION)

    items = catalog["items"]
    if not isinstance(items, list) or len(items) < min_items:
        raise ValueError("Catalog has %d items; minimum is %d" % (len(items), min_items))

    seen_barcodes = set()
    seen_catalog_ids = set()
    seen_names = set()
    for index, item in enumerate(items):
        label = "item %d (%s)" % (index, item.get("name", "<no name>"))
        if set(item) != CATALOG_ITEM_FIELDS:
            raise ValueError("%s has wrong field set: %s" % (label, sorted(set(item) ^ CATALOG_ITEM_FIELDS)))

        for field in ("catalog_id", "name", "company", "unit", "barcode", "batchNumber", "packFormatRaw"):
            if not isinstance(item[field], str):
                raise ValueError("%s field %s must be a string" % (label, field))
        if not item["name"].strip() or not item["company"].strip() or not item["unit"].strip():
            raise ValueError("%s has a blank required field" % label)

        if item["category"] != "Medicine":
            raise ValueError("%s category must be Medicine" % label)
        if item["batchNumber"] != BATCH_NUMBER:
            raise ValueError("%s batchNumber must be CATALOG" % label)
        if item["expiryDate"] != PLACEHOLDER_EXPIRY:
            raise ValueError("%s expiryDate must be the placeholder" % label)
        if item["purchasePrice"] != 0 or item["mrp"] != 0:
            raise ValueError("%s must not carry source prices" % label)
        if item["stockQuantity"] != 0 or item["stockQuantityUnit"] != "pills":
            raise ValueError("%s must emit zero base-pill stock" % label)
        if item["stripsPerBox"] is not None:
            raise ValueError("%s stripsPerBox must be null" % label)
        if item["isDivisible"] is not False:
            raise ValueError("%s isDivisible must be false in the starter catalog" % label)
        if item["scheduleType"] not in ALLOWED_SCHEDULES:
            raise ValueError("%s has an unknown scheduleType" % label)

        pps = item["pillsPerStrip"]
        if not isinstance(pps, int) or isinstance(pps, bool) or pps < 1 or pps > 200:
            raise ValueError("%s has invalid pillsPerStrip" % label)
        is_strip = item["unit"].lower().startswith("strip")
        if not is_strip and pps != 1:
            raise ValueError("%s is non-strip but pillsPerStrip != 1" % label)

        expected_catalog_id = catalog_id_for(item["name"], item["company"], item["unit"])
        if item["catalog_id"] != expected_catalog_id:
            raise ValueError("%s catalog_id is not deterministic" % label)
        if not re.fullmatch(r"[0-9A-F]{%d}" % CATALOG_ID_LENGTH, item["catalog_id"]):
            raise ValueError("%s catalog_id format is invalid" % label)
        if item["catalog_id"] in seen_catalog_ids:
            raise ValueError("%s has a duplicate catalog_id" % label)
        seen_catalog_ids.add(item["catalog_id"])

        expected_barcode = barcode_for(item["name"], item["company"], item["unit"])
        if item["barcode"] != expected_barcode:
            raise ValueError("%s barcode is not deterministic" % label)
        if not re.fullmatch(r"BTM-[0-9A-F]{12}", item["barcode"]):
            raise ValueError("%s barcode format is invalid" % label)
        if item["barcode"] in seen_barcodes:
            raise ValueError("%s has a duplicate barcode" % label)
        seen_barcodes.add(item["barcode"])

        name_key = (item["name"].strip().casefold(), item["company"].strip().casefold(), item["unit"].strip().casefold())
        if name_key in seen_names:
            raise ValueError("%s is a duplicate catalog row" % label)
        seen_names.add(name_key)

    if contract.get("name", {}).get("minLength", 0) > 0:
        for item in items:
            if len(item["name"]) < contract["name"]["minLength"]:
                raise ValueError("item name is shorter than schema minLength")


def write_source_ledger(path, selected):
    fieldnames = [
        "selectionRank", "catalog_id", "sourceId", "name", "company",
        "genericName", "unit", "pillsPerStrip", "packFormatRaw",
        "isPrescriptionRequired", "scheduleType", "reviewStatus", "confidence",
    ]
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames)
        writer.writeheader()
        for item in selected:
            writer.writerow({field: item.get(field, "") for field in fieldnames})


def write_json(path, payload):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(payload, handle, ensure_ascii=False, indent=2)
        handle.write("\n")


def main(argv=None):
    args = parse_args(argv)
    if args.target < args.min_items:
        raise ValueError("--target (%d) cannot be smaller than --min-items (%d)" % (args.target, args.min_items))
    if not 0 < args.strip_ratio < 1:
        raise ValueError("--strip-ratio must be between 0 and 1")

    source_path = args.source
    downloaded = False
    if not source_path:
        source_path = os.path.join(
            tempfile.gettempdir(),
            "btm_indian_medicine_%s.csv" % SOURCE_COMMIT[:12],
        )
        if not os.path.exists(source_path):
            download_source(SOURCE_URL, source_path)
            downloaded = True
        else:
            print("Using cached source: %s" % source_path)
    if not os.path.exists(source_path):
        raise ValueError("Source CSV not found: %s" % source_path)

    source_sha = sha256_file(source_path)
    candidates = read_candidates(source_path)
    selected = select_candidates(candidates, args.target, args.strip_ratio)
    catalog = build_catalog(selected)
    if len(catalog["items"]) != args.target:
        raise ValueError(
            "Catalog has %d rows; exact target is %d" % (len(catalog["items"]), args.target)
        )
    validate_catalog(catalog, args.schema, args.min_items)

    write_json(args.output, catalog)
    output_sha = sha256_file(args.output)
    write_source_ledger(args.source_ledger, selected)

    strip_count = sum(1 for item in catalog["items"] if item["unit"].lower().startswith("strip"))
    rx_count = sum(1 for item in catalog["items"] if item["isPrescriptionRequired"])
    manifest = {
        "catalogName": "Indian pharmacy starter catalog",
        "schemaVersion": CATALOG_SCHEMA_VERSION,
        "generatedAt": dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat(),
        "itemCount": len(catalog["items"]),
        "uniqueCatalogIds": len({item["catalog_id"] for item in catalog["items"]}),
        "catalogIdFormat": "sha256(name|company|unit) first %d uppercase hex chars" % CATALOG_ID_LENGTH,
        "stripItemCount": strip_count,
        "nonStripItemCount": len(catalog["items"]) - strip_count,
        "rxHintCount": rx_count,
        "source": {
            "repository": SOURCE_REPO,
            "commit": SOURCE_COMMIT,
            "url": SOURCE_URL,
            "license": SOURCE_LICENSE,
            "licenseUrl": SOURCE_LICENSE_URL,
            "sha256": source_sha,
            "downloadedForThisRun": downloaded,
        },
        "changes": [
            "Source prices dropped; purchasePrice and mrp are 0.",
            "Discontinued rows filtered out.",
            "Common retail forms only; low-confidence pack labels skipped.",
            "High-frequency Indian pharmacy brands pulled to the front.",
            "Pack labels normalized into BTM strip/non-strip units.",
            "Generic names joined from the two source composition fields.",
            "Conservative Rx hints applied; exact legal schedule is not asserted.",
            "Stable catalog_id added from sha256(name|company|unit) for per-store overlays.",
            "Zero stock, month/year placeholder expiry (YYYY-MM), CATALOG batch and deterministic barcodes added.",
        ],
        "review": {
            "status": "public_mit_auto",
            "pharmacistReviewRequired": True,
            "note": "Reference list only. Verify MRP, batch, expiry, Rx status and schedule before billing.",
        },
        "outputs": {
            "catalog": os.path.relpath(args.output, PROJECT_DIR).replace("\\", "/"),
            "catalogSha256": output_sha,
            "sourceLedger": os.path.relpath(args.source_ledger, PROJECT_DIR).replace("\\", "/"),
            "schema": os.path.relpath(args.schema, PROJECT_DIR).replace("\\", "/"),
        },
    }
    write_json(args.manifest, manifest)

    print("Catalog: %s" % os.path.relpath(args.output, PROJECT_DIR))
    print("Rows: %d (strip=%d, non-strip=%d, Rx hints=%d)" % (
        len(catalog["items"]), strip_count, len(catalog["items"]) - strip_count, rx_count
    ))
    print("Catalog sha256: %s" % output_sha)
    print("Manifest: %s" % os.path.relpath(args.manifest, PROJECT_DIR))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print("ERROR: %s" % exc, file=sys.stderr)
        sys.exit(1)
