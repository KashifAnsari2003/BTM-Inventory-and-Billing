#!/usr/bin/env python3
"""
BTM SoundboxTracker - Independent 2-Stage Offline Bill-to-Catalog Bridge
------------------------------------------------------------------------
This is a standalone PC-side companion for the Android app. It converts
wholesaler bill photos into form_drafts.json, which the app imports.

Stage 1 (Raw Bill Vault):
  Reads bill images from --input-dir (default: ./input_bills), auto-rotates
  (0/90/180/270) using RapidOCR, groups OCR boxes into rows, detects header
  column anchors, and writes a per-input-dir checkpoint and raw bill vault.

Stage 2 (Retail Filter):
  Normalizes the vault into form_drafts.json matching catalog.schema.json.
  Item/PACK/BATCH/EXP/RATE/MRP are read using header-anchored x-coordinates,
  so complete medicine names and strengths are preserved.

stockQuantity in the catalog is ALWAYS 0 for historical bill imports. The
cashier confirms real shelf strips on the first sale in PosBillingScreen and
the app stores the count as total single pills/pieces.

Usage:
  python generate_form_drafts.py
  python generate_form_drafts.py --input-dir "C:\\path\\to\\bills" --output drafts.json
  python generate_form_drafts.py --input-dir "C:\\path\\to\\bills" --reset

Dependencies are NOT installed automatically. Install once, manually:
  pip install opencv-python rapidocr-onnxruntime
"""

import argparse
import hashlib
import json
import os
import re
import shutil

try:
    import cv2
except ImportError:
    cv2 = None

try:
    from rapidocr_onnxruntime import RapidOCR
except ImportError:
    RapidOCR = None


PROJECT_DIR = os.path.dirname(os.path.abspath(__file__))
DEFAULT_INPUT_BILLS_DIR = os.path.join(PROJECT_DIR, "input_bills")
DEFAULT_OUTPUT = os.path.join(PROJECT_DIR, "form_drafts.json")
CATALOG_SCHEMA_FILE = os.path.join(PROJECT_DIR, "catalog.schema.json")

LEGACY_RAW_BILLS_JSON = os.path.join(PROJECT_DIR, "raw_bills.json")
LEGACY_PROCESSED_LOG_JSON = os.path.join(PROJECT_DIR, "processed_log.json")

# Per-input-dir cache. The key is derived from the absolute input path, so
# changing --input-dir can never reuse another folder's OCR checkpoint.
CACHE_DIR = os.path.join(PROJECT_DIR, ".ocr_cache")

CATALOG_SCHEMA_VERSION = 2
CATALOG_ITEM_FIELDS = {
    "catalog_id", "name", "genericName", "company", "unit", "category",
    "barcode", "batchNumber", "expiryDate", "purchasePrice", "mrp",
    "stockQuantity", "stockQuantityUnit", "pillsPerStrip", "stripsPerBox",
    "isDivisible", "isPrescriptionRequired", "scheduleType", "packFormatRaw",
}
CATALOG_ID_LENGTH = 16

HEADER_KEYWORDS = [
    "MRP", "BATCH", "EXP", "QTY", "RATE", "SCH", "FREE", "AMOUNT",
    "PACK", "ITEM", "PRODUCT", "DISC", "TAX", "HSN", "NET", "B.NO",
]

# Header aliases are matched against normalized text (letters/digits only).
HEADER_ALIASES = {
    "ITEM": ("ITEM", "PRODUCT", "DESCRIPTION", "MEDICINE", "DRUG"),
    "PACK": ("PACK", "PACKING", "PKD"),
    "BATCH": ("BATCH", "B NO", "BT NO", "SR NO", "LOT", "LOT NO"),
    "EXP": ("EXP", "EXPIRY", "EXPDATE", "DUE DATE", "DUE"),
    "RATE": ("RATE", "PURCHASE RATE", "COST", "P R"),
    "MRP": ("MRP", "M R P", "RETAIL PRICE", "MARKED RETAIL PRICE"),
    "QTY": ("QTY", "QUANTITY"),
    "FREE": ("FREE", "FR"),
    "AMOUNT": ("AMOUNT", "AMT", "NET AMOUNT", "VALUE"),
    "HSN": ("HSN", "SAC CODE"),
    "MFG": ("MFG", "MANUFACTURER", "MFR"),
    "LOC": ("LOC", "LOCATION", "RACK"),
}

EXCLUDE_BOILERPLATE = [
    "GST", "PHARMACEUTICAL", "DISTRIBUTORS", "KADRABAD", "OPPOSITE",
    "PARBHANI", "GSTIN", "PAN", "DL NO", "DRUG", "REVERSE CHARGE",
    "POS", "TOTITEM", "S.MAN", "NOTE", "BANK", "TERM", "TERMS",
    "TOTAL", "AMOUNT IN WORDS", "CONTINUED", "CUSTOMER", "PARTY",
    "INVOICE NO", "DL.NO", "GROUND FLOOR", "PROPERTY", "STATION",
]

MFG_CODES = [
    "GSK", "SUN", "CIPLA", "ALEMBIC", "MICRO", "MANKIND", "ABBOTT",
    "ZYDUS", "TORRENT", "LUPIN", "GLENMARK", "INTAS", "CADILA", "ALKEM",
    "DR.REDDY", "ARISTO", "IPCA", "MACLEODS", "PFIZER", "SANOFI", "JNJ",
]

# Short manufacturer codes printed in the MFG column of wholesaler bills.
MFG_ALIASES = {
    "MAN": "MANKIND",
    "ZYD": "ZYDUS",
    "SUN": "SUN",
    "CIP": "CIPLA",
    "ABB": "ABBOTT",
    "TOR": "TORRENT",
    "LUP": "LUPIN",
    "GLN": "GLENMARK",
    "ALK": "ALKEM",
    "IPCA": "IPCA",
}

UNREADABLE_EXPIRY = "2099-12"
DATE_RE = re.compile(r"^(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?$")
NUMBER_RE = re.compile(r"^\d+(?:\.\d+)?$")
BATCH_RE = re.compile(r"^[A-Z0-9]{4,12}$")
PACK_RE = re.compile(r"^(\d+)\s*(TAB|CAP|PILL|S|T|ML|GM|G|TABS|CAPS|TABLETS|CAPSULES)$", re.I)
NON_BATCH_WORDS = {
    "TABLET", "TABLETS", "CAPSULE", "CAPSULES", "SYRUP", "STRIP",
    "BOTTLE", "TUBE", "SACHET", "INJECTION", "M.R.P", "MRP", "BATCH",
    "EXPIRY", "DATE", "AMOUNT", "HSN", "MFG", "PACK", "ITEM", "PRODUCT",
}


def parse_args(argv=None):
    parser = argparse.ArgumentParser(
        description="Convert wholesaler bill photos into catalog.schema.json v1 form_drafts.json."
    )
    parser.add_argument(
        "--input-dir", default=DEFAULT_INPUT_BILLS_DIR,
        help="Folder containing bill images (default: ./input_bills). Any folder, any number of images."
    )
    parser.add_argument(
        "--output", default=DEFAULT_OUTPUT,
        help="Where to write form_drafts.json (default: ./form_drafts.json)."
    )
    parser.add_argument(
        "--schema", default=CATALOG_SCHEMA_FILE,
        help="Locked catalog schema file (default: ./catalog.schema.json)."
    )
    parser.add_argument(
        "--reset", action="store_true",
        help="Clear the checkpoint, raw vault, and output for this --input-dir before running."
    )
    return parser.parse_args(argv)


def cache_paths_for(input_dir):
    """Checkpoint and raw vault are keyed by the absolute input directory."""
    key = hashlib.sha256(os.path.abspath(input_dir).encode("utf-8")).hexdigest()[:16]
    os.makedirs(CACHE_DIR, exist_ok=True)
    return (
        os.path.join(CACHE_DIR, "raw_bills_%s.json" % key),
        os.path.join(CACHE_DIR, "processed_log_%s.json" % key),
    )


def migrate_legacy_cache(input_dir, raw_path, checkpoint_path):
    if os.path.normcase(os.path.abspath(input_dir)) != os.path.normcase(DEFAULT_INPUT_BILLS_DIR):
        return
    pairs = (
        (LEGACY_PROCESSED_LOG_JSON, checkpoint_path),
        (LEGACY_RAW_BILLS_JSON, raw_path),
    )
    for legacy, target in pairs:
        if os.path.exists(legacy) and not os.path.exists(target):
            shutil.copyfile(legacy, target)
            print("Migrated legacy file: %s" % os.path.basename(legacy))


def reset_for_input(input_dir, raw_path, checkpoint_path, output_path):
    for path in (checkpoint_path, raw_path, output_path):
        if os.path.exists(path):
            os.remove(path)
            print("Reset: removed %s" % os.path.basename(path))


def pills_per_pack(unit):
    """Mirror StockUtils.parsePiecesPerPack: strips carry pills, others are 1 piece."""
    trimmed = unit.strip()
    if not trimmed.lower().startswith("strip"):
        return 1
    digits = re.search(r"\d+", trimmed)
    return int(digits.group(0)) if digits else 10


def catalog_id_for(name, company, unit):
    """Same identity rule as the bundled catalog: sha256(name|company|unit) prefix."""
    raw = "%s|%s|%s" % (name, company, unit)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:CATALOG_ID_LENGTH].upper()


def validate_catalog(catalog, schema_file=CATALOG_SCHEMA_FILE):
    """Fail fast if the generated catalog does not match the locked schema."""
    if not os.path.exists(schema_file):
        raise ValueError("Locked catalog schema is missing: %s" % schema_file)

    with open(schema_file, "r", encoding="utf-8") as f:
        schema = json.load(f)

    item_schema = schema.get("$defs", {}).get("catalogItem", {})
    required = set(item_schema.get("required", []))
    properties = set(item_schema.get("properties", {}))
    if required != CATALOG_ITEM_FIELDS or properties != CATALOG_ITEM_FIELDS:
        raise ValueError("catalog.schema.json fields drifted from CATALOG_ITEM_FIELDS")
    if schema.get("properties", {}).get("schemaVersion", {}).get("const") != CATALOG_SCHEMA_VERSION:
        raise ValueError("catalog.schema.json schemaVersion const must be %d" % CATALOG_SCHEMA_VERSION)
    item_props = item_schema.get("properties", {})
    if item_props.get("stockQuantity", {}).get("const") != 0:
        raise ValueError("catalog.schema.json stockQuantity const must be 0")
    if item_props.get("stockQuantityUnit", {}).get("const") != "pills":
        raise ValueError('catalog.schema.json stockQuantityUnit const must be "pills"')

    if not isinstance(catalog, dict) or set(catalog) != {"schemaVersion", "items"}:
        raise ValueError("Catalog must be an object with exactly schemaVersion and items")
    if catalog["schemaVersion"] != CATALOG_SCHEMA_VERSION:
        raise ValueError("Catalog schemaVersion must be %d" % CATALOG_SCHEMA_VERSION)
    items = catalog["items"]
    if not isinstance(items, list):
        raise ValueError("Catalog items must be an array")

    for index, item in enumerate(items):
        where = "items[%d]" % index
        if not isinstance(item, dict):
            raise ValueError("%s must be an object" % where)
        missing = CATALOG_ITEM_FIELDS - set(item)
        unexpected = set(item) - CATALOG_ITEM_FIELDS
        if missing or unexpected:
            raise ValueError(
                "%s fields must match catalog.schema.json exactly "
                "(missing=%s, unexpected=%s)" % (where, sorted(missing), sorted(unexpected))
            )
        for field in ("name", "unit", "batchNumber"):
            if not isinstance(item[field], str) or not item[field].strip():
                raise ValueError("%s.%s must be a non-empty string" % (where, field))
        for field in ("catalog_id", "genericName", "company", "barcode", "packFormatRaw"):
            if not isinstance(item[field], str):
                raise ValueError("%s.%s must be a string" % (where, field))
        if not re.fullmatch(r"[0-9A-F]{%d}" % CATALOG_ID_LENGTH, item["catalog_id"] or ""):
            raise ValueError("%s.catalog_id must be %d uppercase hex characters" % (where, CATALOG_ID_LENGTH))
        expected_catalog_id = catalog_id_for(item["name"], item["company"], item["unit"])
        if item["catalog_id"] != expected_catalog_id:
            raise ValueError("%s.catalog_id must equal sha256(name|company|unit) prefix" % where)
        if item["category"] != "Medicine":
            raise ValueError('%s.category must be "Medicine"' % where)
        if not re.fullmatch(r"\d{4}-\d{2}", item["expiryDate"] or ""):
            raise ValueError("%s.expiryDate must be YYYY-MM" % where)
        for field in ("purchasePrice", "mrp"):
            value = item[field]
            if isinstance(value, bool) or not isinstance(value, (int, float)) or value < 0:
                raise ValueError("%s.%s must be a non-negative number" % (where, field))
        for field in ("stockQuantity", "pillsPerStrip"):
            value = item[field]
            if type(value) is not int or value < (0 if field == "stockQuantity" else 1):
                raise ValueError("%s.%s must be an integer >= %d" % (where, field, 0 if field == "stockQuantity" else 1))
        if item["stockQuantity"] != 0:
            raise ValueError("%s.stockQuantity must be 0 for historical bill imports" % where)
        if item["stockQuantityUnit"] != "pills":
            raise ValueError('%s.stockQuantityUnit must be "pills"' % where)
        strips_per_box = item["stripsPerBox"]
        if strips_per_box is not None and (type(strips_per_box) is not int or strips_per_box < 1):
            raise ValueError("%s.stripsPerBox must be an integer >= 1 or null" % where)
        for field in ("isDivisible", "isPrescriptionRequired"):
            if type(item[field]) is not bool:
                raise ValueError("%s.%s must be a boolean" % (where, field))
        allowed_schedule_tags = ("Schedule H1", "Schedule H", "Schedule G", "Narcotic")
        raw_schedule = item["scheduleType"]
        if raw_schedule != "General":
            if not isinstance(raw_schedule, str) or not raw_schedule:
                raise ValueError("%s.scheduleType must be General or pipe-separated schedule tags" % where)
            schedule_tags = raw_schedule.split("|")
            if len(schedule_tags) != len(set(schedule_tags)) or any(
                tag not in allowed_schedule_tags for tag in schedule_tags
            ):
                raise ValueError("%s.scheduleType has invalid or duplicate schedule tags" % where)
        if item["isDivisible"] != (item["pillsPerStrip"] > 1):
            raise ValueError("%s.isDivisible must equal (pillsPerStrip > 1)" % where)
    return items


def find_invoice_images(input_dir):
    if not os.path.exists(input_dir):
        os.makedirs(input_dir, exist_ok=True)

    valid_extensions = (".jpg", ".jpeg", ".png", ".webp", ".bmp")
    images = []
    for fname in os.listdir(input_dir):
        fpath = os.path.join(input_dir, fname)
        if os.path.isfile(fpath) and fname.lower().endswith(valid_extensions) and not fname.startswith("."):
            images.append(fpath)
    return sorted(images)


def rotate_image(img, angle):
    if angle == 90:
        return cv2.rotate(img, cv2.ROTATE_90_CLOCKWISE)
    elif angle == 180:
        return cv2.rotate(img, cv2.ROTATE_180)
    elif angle == 270:
        return cv2.rotate(img, cv2.ROTATE_90_COUNTERCLOCKWISE)
    return img


def count_header_keywords(boxes_and_texts):
    count = 0
    if not boxes_and_texts:
        return 0
    for item in boxes_and_texts:
        txt = item[1].upper()
        for kw in HEADER_KEYWORDS:
            if kw in txt:
                count += 1
    return count


def run_ocr_auto_oriented(ocr_engine, image_path):
    img = cv2.imread(image_path)
    if img is None:
        return None, 0

    best_angle = 0
    best_count = -1
    best_results = None

    for angle in [0, 90, 180, 270]:
        rot = rotate_image(img, angle)
        results, _ = ocr_engine(rot)
        cnt = count_header_keywords(results)
        if cnt > best_count:
            best_count = cnt
            best_angle = angle
            best_results = results
        if best_count >= 4:
            break

    return best_results, best_angle


def group_boxes_into_rows(ocr_results):
    if not ocr_results:
        return []

    items = []
    for box, text, score in ocr_results:
        if score > 0.3 and text.strip():
            ys = [p[1] for p in box]
            xs = [p[0] for p in box]
            y_center = sum(ys) / len(ys)
            x_center = sum(xs) / len(xs)
            height = max(ys) - min(ys)
            items.append({
                "box": box,
                "text": text.strip(),
                "score": score,
                "y_center": y_center,
                "x_center": x_center,
                "height": height,
                "min_x": min(xs),
                "max_x": max(xs),
            })

    if not items:
        return []

    items.sort(key=lambda item: item["y_center"])

    rows = []
    current_row = [items[0]]
    avg_height = sum(i["height"] for i in items) / len(items)
    threshold = max(12.0, avg_height * 0.6)

    for item in items[1:]:
        curr_y = sum(i["y_center"] for i in current_row) / len(current_row)
        if abs(item["y_center"] - curr_y) <= threshold:
            current_row.append(item)
        else:
            current_row.sort(key=lambda i: i["min_x"])
            rows.append(current_row)
            current_row = [item]

    if current_row:
        current_row.sort(key=lambda i: i["min_x"])
        rows.append(current_row)
    return rows


def normalized_header_text(text):
    return re.sub(r"[^A-Z0-9]+", " ", text.upper())


def header_alias_score(text):
    normalized = normalized_header_text(text)
    score = 0
    for aliases in HEADER_ALIASES.values():
        if any(re.search(r"\b%s\b" % re.escape(alias), normalized) for alias in aliases):
            score += 1
    return score


def extract_header_columns(rows):
    """Anchor ITEM/PACK/BATCH/EXP/RATE/MRP (and friends) to header x positions."""
    best_columns = {}
    best_score = 0
    for row in rows:
        columns = {}
        score = 0
        for item in row:
            normalized = normalized_header_text(item["text"])
            for column, aliases in HEADER_ALIASES.items():
                if column in columns:
                    continue
                if any(re.search(r"\b%s\b" % re.escape(alias), normalized) for alias in aliases):
                    columns[column] = item["x_center"]
                    score += 1
        if score > best_score:
            best_score = score
            best_columns = columns
    return best_columns


def extract_table_rows_from_ocr(rows):
    extracted_rows = []
    for row in rows:
        row_text = " ".join(item["text"] for item in row)
        upper_text = row_text.upper()

        if len(row) >= 2 and not any(bp in upper_text for bp in EXCLUDE_BOILERPLATE):
            extracted_rows.append({
                "raw_text": row_text,
                "items": [
                    {"text": item["text"], "x": item["x_center"], "y": item["y_center"]}
                    for item in row
                ],
            })
    return extracted_rows


def load_checkpoint(path, current_basenames):
    data = {"processed_files": [], "raw_bills": {}, "signatures": {}}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as f:
                loaded = json.load(f)
            if isinstance(loaded, dict):
                data.update(loaded)
        except Exception:
            pass

    current = set(current_basenames)
    data["raw_bills"] = {
        name: bill for name, bill in data.get("raw_bills", {}).items() if name in current
    }
    data["processed_files"] = [
        name for name in data.get("processed_files", []) if name in current
    ]
    data["signatures"] = {
        name: sig for name, sig in data.get("signatures", {}).items() if name in current
    }
    return data


def save_checkpoint(path, data):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2)


def file_signature(path):
    stat = os.stat(path)
    return "%d:%d" % (stat.st_size, stat.st_mtime_ns)


def run_stage_1(image_paths, input_dir, raw_path, checkpoint_path):
    print("\n--- STAGE 1: RAW BILL VAULT (OFFLINE OCR) ---")
    if cv2 is None or RapidOCR is None:
        raise SystemExit(
            "Missing OCR dependencies. Install them manually once, then re-run:\n"
            "  pip install opencv-python rapidocr-onnxruntime"
        )

    ocr_engine = RapidOCR()
    basenames = [os.path.basename(p) for p in image_paths]
    checkpoint = load_checkpoint(checkpoint_path, basenames)
    processed_files = set(checkpoint["processed_files"])
    signatures = checkpoint["signatures"]
    raw_bills = checkpoint["raw_bills"]

    unprocessed = [
        path for path in image_paths
        if os.path.basename(path) not in processed_files
        or signatures.get(os.path.basename(path)) != file_signature(path)
        or os.path.basename(path) not in raw_bills
    ]
    print("Input folder: %s" % os.path.abspath(input_dir))
    print("Found %d bill image(s); %d to process." % (len(image_paths), len(unprocessed)))

    for idx, img_path in enumerate(unprocessed, 1):
        bname = os.path.basename(img_path)
        print("[%d/%d] Processing %s..." % (idx, len(unprocessed), bname), end="", flush=True)
        try:
            ocr_results, angle = run_ocr_auto_oriented(ocr_engine, img_path)
            rows = group_boxes_into_rows(ocr_results)
            columns = extract_header_columns(rows)
            table_data = extract_table_rows_from_ocr(rows)

            raw_bills[bname] = {
                "file": bname,
                "angle": angle,
                "columns": columns,
                "extracted_rows": table_data,
            }
            processed_files.add(bname)
            signatures[bname] = file_signature(img_path)

            checkpoint["processed_files"] = sorted(processed_files)
            checkpoint["signatures"] = signatures
            checkpoint["raw_bills"] = raw_bills
            save_checkpoint(checkpoint_path, checkpoint)
            with open(raw_path, "w", encoding="utf-8") as f:
                json.dump(raw_bills, f, indent=2)

            print(" OK (rotated %d deg, %d rows, %d header columns)." % (angle, len(table_data), len(columns)))
        except Exception as e:
            print(" ERROR: %s" % e)

    print("Stage 1 complete. Raw vault: %s" % raw_path)
    return raw_bills


def parse_expiry_date(exp_str):
    if not exp_str:
        return UNREADABLE_EXPIRY

    exp_clean = re.sub(r"[^\d/-]", "", exp_str.strip())
    parts = re.split(r"[/-]", exp_clean)
    month = 12
    year = 2099

    if len(parts) == 2:
        m, y = parts[0], parts[1]
        if len(m) == 4 and len(y) <= 2:
            m, y = y, m
        month = int(m) if m.isdigit() and 1 <= int(m) <= 12 else 12
        if len(y) == 2:
            year = 2000 + int(y)
        elif len(y) == 4:
            year = int(y)
    elif len(parts) == 3:
        y = parts[2]
        m = parts[1]
        month = int(m) if m.isdigit() and 1 <= int(m) <= 12 else 12
        year = int(y) if len(y) == 4 else (2000 + int(y) if len(y) == 2 else 2099)

    return "%04d-%02d" % (year, month)


def extract_pack_unit(text_str):
    upper = text_str.upper()

    strip_match = re.search(r"(\d+)\s*(?:TAB|CAP|PILL|S|T)\b", upper)
    if strip_match:
        pills = int(strip_match.group(1))
        return "Strip (%d pills)" % pills

    ml_match = re.search(r"(\d+)\s*ML\b", upper)
    if ml_match:
        ml = int(ml_match.group(1))
        return "Bottle (%d ml)" % ml

    gm_match = re.search(r"(\d+)\s*(?:GM|G)\b", upper)
    if gm_match:
        gm = int(gm_match.group(1))
        return "Tube (%d g)" % gm if "GEL" in upper or "CREAM" in upper or "OINT" in upper else "Pack (%d)" % gm

    if "TAB" in upper or "CAP" in upper or "TABLET" in upper or "CAPSULE" in upper:
        return "Strip (10 pills)"
    if "SYRUP" in upper or "SUSP" in upper or "LIQUID" in upper or "SOLUTION" in upper:
        return "Bottle (100 ml)"
    if "SACHET" in upper or "POUCH" in upper:
        return "Sachet (1)"
    if "TUBE" in upper or "CREAM" in upper or "GEL" in upper:
        return "Tube (1)"
    return "Pack (1)"


def unit_from_pack_text(pack_text, raw_text):
    if not pack_text:
        return extract_pack_unit(raw_text)
    upper = pack_text.upper()
    match = re.search(r"(\d+)", upper)
    size = int(match.group(1)) if match else 10
    if any(k in upper for k in ("TAB", "CAP", "PILL")):
        return "Strip (%d pills)" % max(size, 1)
    if "ML" in upper:
        return "Bottle (%d ml)" % max(size, 1)
    if "GM" in upper or re.search(r"\d+G\b", upper):
        return "Tube (%d g)" % max(size, 1) if any(k in raw_text.upper() for k in ("GEL", "CREAM", "OINT")) else "Pack (%d)" % max(size, 1)
    return extract_pack_unit(raw_text)


def split_into_atoms(row_dict):
    """Split merged OCR boxes into word atoms while preserving x ordering."""
    atoms = []
    for box in sorted(row_dict.get("items", []), key=lambda b: b.get("x", 0.0)):
        base_x = float(box.get("x", 0.0))
        cursor = 0
        for part in re.split(r"\s+", box["text"].strip()):
            if not part:
                continue
            atoms.append({"text": part, "x": base_x + cursor})
            cursor += len(part) + 1
    atoms.sort(key=lambda a: a["x"])
    return atoms


def nearest_atom(x, candidates, tolerance):
    if x is None or not candidates:
        return None
    closest = min(candidates, key=lambda a: abs(a["x"] - x))
    return closest if abs(closest["x"] - x) <= tolerance else None


def space_out_name_token(text):
    """Restore spaces lost when OCR merges e.g. AUGMENTIN625MGTAB into one box."""
    text = re.sub(r"(?<=[A-Za-z])(?=\d)|(?<=\d)(?=[A-Za-z])", " ", text)
    text = re.sub(
        r"(?<=[A-Za-z])(TABS?|CAPS?|TABLETS?|CAPSULES?|MG|ML|GM)\b",
        r" \1", text, flags=re.I
    )
    return re.sub(r"\s+", " ", text).strip()


def parse_row_to_item(row_dict, columns=None):
    """Header-anchored x-coordinate parser. Keeps full names and strengths."""
    raw_text = row_dict.get("raw_text", "")
    item_boxes = row_dict.get("items", [])
    if not raw_text or len(item_boxes) < 2:
        return None

    upper_text = raw_text.upper()
    if any(bp in upper_text for bp in EXCLUDE_BOILERPLATE):
        return None
    if header_alias_score(raw_text) >= 3:
        return None  # header row, not a product row

    columns = columns or {}
    atoms = split_into_atoms(row_dict)
    if not atoms:
        return None

    all_x = [a["x"] for a in atoms]
    span = max(all_x) - min(all_x) if len(all_x) > 1 else 1.0
    tolerance = max(120.0, span * 0.12)

    def clean_atom_text(text):
        return text.strip().strip(".,:;")

    # Dates: the rightmost date on a product row is the expiry date.
    dates = []
    for atom in atoms:
        text = clean_atom_text(atom["text"])
        if DATE_RE.fullmatch(text):
            dates.append(atom)
    exp_atom = dates[-1] if dates else None
    expiry_date = parse_expiry_date(clean_atom_text(exp_atom["text"])) if exp_atom else UNREADABLE_EXPIRY

    # Pack column: header anchor first, otherwise semantic pattern.
    pack_candidates = [
        atom for atom in atoms if PACK_RE.fullmatch(clean_atom_text(atom["text"]))
    ]
    pack_atom = nearest_atom(columns.get("PACK"), pack_candidates, tolerance)
    if pack_atom is None and pack_candidates:
        pack_atom = pack_candidates[-1]
    pack_text = clean_atom_text(pack_atom["text"]) if pack_atom else ""
    unit = unit_from_pack_text(pack_text, raw_text)
    pills_per_strip = pills_per_pack(unit)

    # Batch column: header anchor, else last batch-like atom before the dates.
    before_dates = [a for a in atoms if exp_atom is None or a["x"] < exp_atom["x"]]
    batch_candidates = []
    for atom in before_dates:
        text = clean_atom_text(atom["text"]).upper()
        if BATCH_RE.fullmatch(text) and text not in NON_BATCH_WORDS and not text.isdigit():
            if PACK_RE.fullmatch(text):
                continue
            batch_candidates.append(atom)
    batch_atom = nearest_atom(columns.get("BATCH"), batch_candidates, tolerance)
    if batch_atom is None and batch_candidates:
        batch_atom = batch_candidates[-1]
    batch_number = clean_atom_text(batch_atom["text"]).upper() if batch_atom else "BATCH-%s" % (
        hashlib.sha256(raw_text.encode("utf-8")).hexdigest()[:6].upper()
    )

    # Numbers: exclude dates and HSN-sized digit runs. Rightmost number is amount.
    numbers = []
    for atom in atoms:
        text = clean_atom_text(atom["text"]).replace(",", "")
        if NUMBER_RE.fullmatch(text) and len(text) != 8:
            numbers.append({"text": text, "x": atom["x"], "value": float(text)})
    numbers.sort(key=lambda n: n["x"])
    if not numbers:
        return None

    amount_atom = numbers[-1]
    decimals = [n for n in numbers[:-1] if "." in n["text"]]
    integers = [n for n in numbers[:-1] if "." not in n["text"]]

    # RATE/MRP: header anchors when they really point at decimals, otherwise
    # min/max of the decimal pair (MRP >= rate). Never use the line amount.
    rate_atom = nearest_atom(columns.get("RATE"), decimals, tolerance)
    mrp_atom = nearest_atom(columns.get("MRP"), decimals, tolerance)
    if rate_atom is None or mrp_atom is None or rate_atom is mrp_atom:
        if len(decimals) >= 2:
            values = sorted(decimals, key=lambda n: n["value"])
            rate_atom, mrp_atom = values[0], values[-1]
        elif len(decimals) == 1:
            rate_atom = mrp_atom = decimals[0]

    if rate_atom is not None:
        rate = rate_atom["value"]
    elif integers:
        rate = integers[-1]["value"]
    else:
        rate = 0.0
    mrp = mrp_atom["value"] if mrp_atom is not None else rate
    mrp = max(mrp, rate)
    if rate <= 0 and mrp > 0:
        rate = mrp  # avoid zero purchase price when only MRP is readable

    qty = int(integers[0]["value"]) if integers else 1
    if qty <= 0:
        qty = 1

    # Company: MFG column alias/short code.
    company = ""
    for atom in atoms:
        token = clean_atom_text(atom["text"]).upper()
        if token in MFG_ALIASES:
            company = MFG_ALIASES[token]
            break
        if token in MFG_CODES:
            company = token
            break
    if not company:
        for code in MFG_CODES:
            if code in upper_text:
                company = code
                break

    # ITEM column: header anchor to BATCH/PACK boundary. Keep digits/strengths.
    upper_bound = columns.get("BATCH") or columns.get("EXP")
    if upper_bound is None and batch_atom is not None:
        upper_bound = batch_atom["x"]
    lower_bound = columns.get("ITEM")
    # Digits before the pack column are strengths (650, 625, 200) and must
    # stay in the medicine name. Digits after it belong to qty/rate columns.
    name_number_limit = pack_atom["x"] if pack_atom else (
        upper_bound if upper_bound is not None else float("inf")
    )

    name_parts = []
    for atom in atoms:
        text = clean_atom_text(atom["text"])
        upper = text.upper()
        if upper_bound is not None and atom["x"] >= upper_bound - tolerance:
            continue
        if lower_bound is not None and atom["x"] < lower_bound - tolerance:
            continue
        if PACK_RE.fullmatch(upper):
            continue
        if BATCH_RE.fullmatch(upper) and (upper == batch_number.upper() or upper in NON_BATCH_WORDS):
            continue
        if DATE_RE.fullmatch(upper):
            continue
        if NUMBER_RE.fullmatch(upper.replace(",", "")):
            if len(upper) == 8 or atom["x"] >= name_number_limit - tolerance:
                continue
        if upper in MFG_ALIASES or upper in MFG_CODES or len(upper) == 8 and upper.isdigit():
            continue
        if re.fullmatch(r"[A-Z]\d[A-Z0-9]{2,5}", upper):
            continue  # LOC/rack code like R1E3A
        text = re.sub(r"\([^)]*\)", "", text)  # drop embedded (15TABS) pack hint
        text = space_out_name_token(text)
        if len(text) >= 2 and not text.isdigit():
            name_parts.append(text)

    if not name_parts:
        fallback = re.sub(r"^\d+[\.\s]+", "", raw_text)
        fallback = re.sub(r"\b\d{8}\b", "", fallback)
        fallback = re.sub(r"\s+", " ", fallback).strip(" -/.,")
        name_parts = [fallback] if len(fallback) >= 3 else []

    clean_name = re.sub(r"\s+", " ", " ".join(name_parts)).strip().title()
    clean_name = re.sub(r"\bMg\b", "MG", clean_name)
    if not clean_name or len(clean_name) < 3:
        return None

    seed = "%s|%s|%s|%s" % (clean_name, company, unit, batch_number)
    barcode = "BTM-" + hashlib.sha256(seed.encode("utf-8")).hexdigest()[:12].upper()

    return {
        "catalog_id": catalog_id_for(clean_name, company, unit),
        "name": clean_name,
        "genericName": "",
        "company": company,
        "unit": unit,
        "category": "Medicine",
        "barcode": barcode,
        "batchNumber": batch_number,
        "expiryDate": expiry_date,
        "purchasePrice": round(rate, 2),
        "mrp": round(mrp, 2),
        # Historical bill quantity is never today's shelf stock.
        "stockQuantity": 0,
        "stockQuantityUnit": "pills",
        "pillsPerStrip": pills_per_strip,
        "stripsPerBox": None,
        "isDivisible": pills_per_strip > 1,
        "isPrescriptionRequired": False,
        "scheduleType": "General",
        "packFormatRaw": "",
    }


def run_stage_2(raw_bills, output_path, schema_file):
    print("\n--- STAGE 2: RETAIL FILTER & FORM DRAFTS NORMALIZER ---")
    draft_items = []
    global_unit_map = {}

    for bname, bill_data in raw_bills.items():
        columns = bill_data.get("columns", {})
        for row in bill_data.get("extracted_rows", []):
            parsed = parse_row_to_item(row, columns)
            if parsed:
                norm_name = parsed["name"].upper().strip()
                if parsed["unit"] not in ("Strip (10 pills)", "Pack (1)"):
                    global_unit_map[norm_name] = parsed["unit"]
                draft_items.append(parsed)

    for item in draft_items:
        norm_name = item["name"].upper().strip()
        if norm_name in global_unit_map:
            item["unit"] = global_unit_map[norm_name]
            item["pillsPerStrip"] = pills_per_pack(item["unit"])
            item["isDivisible"] = item["pillsPerStrip"] > 1
        item["catalog_id"] = catalog_id_for(item["name"], item["company"], item["unit"])

    unique_map = {}
    for item in draft_items:
        key = "%s_%s" % (item["name"].upper().strip(), item["batchNumber"].upper().strip())
        if key not in unique_map:
            unique_map[key] = item

    final_drafts = list(unique_map.values())
    catalog = {"schemaVersion": CATALOG_SCHEMA_VERSION, "items": final_drafts}
    validate_catalog(catalog, schema_file)

    parent = os.path.dirname(output_path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    temp_path = output_path + ".tmp"
    with open(temp_path, "w", encoding="utf-8") as f:
        json.dump(catalog, f, indent=2)
    os.replace(temp_path, output_path)

    print("Stage 2 complete. Locked catalog (schema v%d): %d unique item(s)." % (
        CATALOG_SCHEMA_VERSION, len(final_drafts)
    ))
    print("Saved to: %s" % output_path)
    return final_drafts


def main(argv=None):
    args = parse_args(argv)
    input_dir = os.path.abspath(args.input_dir)
    output_path = os.path.abspath(args.output)
    schema_file = os.path.abspath(args.schema)
    raw_path, checkpoint_path = cache_paths_for(input_dir)

    print("=" * 75)
    print(" BTM - Independent Offline Bill-to-Catalog Bridge")
    print("=" * 75)

    if args.reset:
        reset_for_input(input_dir, raw_path, checkpoint_path, output_path)
    migrate_legacy_cache(input_dir, raw_path, checkpoint_path)

    images = find_invoice_images(input_dir)
    if not images:
        print("\nNo bill images found in: %s" % input_dir)
        print("Drop images there or pass --input-dir <folder>.")
        return

    raw_bills = run_stage_1(images, input_dir, raw_path, checkpoint_path)
    final_drafts = run_stage_2(raw_bills, output_path, schema_file)

    print("\n" + "=" * 75)
    print("EXTRACTED MEDICINE ITEMS IN %s (%d total):" % (os.path.basename(output_path), len(final_drafts)))
    print("=" * 75)
    for idx, item in enumerate(final_drafts, 1):
        print("\nMedicine #%d:" % idx)
        print("  Name           : %s" % item["name"])
        print("  Company        : %s" % item["company"])
        print("  Pack Unit      : %s" % item["unit"])
        print("  Batch Number   : %s" % item["batchNumber"])
        print("  Expiry Date    : %s" % item["expiryDate"])
        print("  Purchase Price : INR %s" % item["purchasePrice"])
        print("  MRP            : INR %s" % item["mrp"])
        print("  Stock Quantity : %s %s" % (item["stockQuantity"], item["stockQuantityUnit"]))
        print("  Barcode/Code   : %s" % item["barcode"])

    print("\n" + "=" * 75)
    print("Pipeline finished successfully.")
    print("=" * 75)


if __name__ == "__main__":
    main()
