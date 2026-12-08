"""Pipeline: image -> quality -> OCR -> parse -> catalog -> validate -> JSON."""
from __future__ import annotations

import hashlib
from datetime import datetime, timezone
from pathlib import Path

from .catalog import Catalog
from .config import SCHEMA_NAME
from .normalize import lookup_key
from .ocr import recognize
from .orient import choose_rotation, deskew, estimate_skew
from .parser import parse
from .quality import assess, load_image
from .storage import ChatStore
from .validate import validate

EMPTY_DETAILS = {
    "pack": None,
    "hsn": None,
    "gst_rate": None,
    "selling_price": None,
    "supplier": None,
    "invoice_no": None,
    "invoice_date": None,
    "rack": None,
}


def _now() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")


def file_digest(path: str | Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def process_image(
    path: str | Path,
    store: ChatStore,
    catalog: Catalog,
    source_type: str = "telegram",
    source_name: str | None = None,
) -> dict:
    path = Path(path)
    image = load_image(path)
    rotation, image = choose_rotation(image)
    skew = estimate_skew(image)
    image = deskew(image)
    quality = assess(image)
    quality["rotation"] = rotation
    quality["skew_corrected"] = round(skew, 2)

    bill: dict = {
        "schema": SCHEMA_NAME,
        "generated_at": _now(),
        "source": {
            "type": source_type,
            "file": source_name or path.name,
        },
        "quality": quality,
        "items": [],
        "summary": {"total": 0, "catalog": 0, "custom": 0, "review": 0},
    }

    if image is None:
        bill["error"] = "unreadable"
        saved = store.save_bill(bill)
        bill["bill_path"] = str(saved)
        return bill

    words = recognize(image)
    debug: dict = {}
    specs = parse(words, debug)

    items: list[dict] = []
    for spec in specs:
        match = catalog.match(spec.name, spec.company, spec.unit)
        if match.kind == "catalog":
            spec.name = match.name
            spec.company = match.company or spec.company
            spec.unit = match.unit or spec.unit

        spec.match = match.kind
        spec.catalog_id = match.catalog_id
        spec.lookup_key = lookup_key(spec.name, spec.company, spec.unit)
        spec.quantity = None
        spec.stocked = False
        spec.details = dict(EMPTY_DETAILS)
        validate(spec)
        items.append(spec.to_dict())

    bill["items"] = items
    bill["summary"] = {
        "total": len(items),
        "catalog": sum(1 for i in items if i["match"] == "catalog"),
        "custom": sum(1 for i in items if i["match"] == "custom"),
        "review": sum(1 for i in items if i["needs_review"]),
    }

    saved = store.save_bill(bill)
    store.upsert_master(items, saved.name)
    store.save_debug(debug, saved.name)
    bill["bill_path"] = str(saved)
    return bill
