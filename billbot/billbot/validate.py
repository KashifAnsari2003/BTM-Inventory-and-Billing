"""Validation rules applied after catalog enrichment."""
from __future__ import annotations

import re
from datetime import date

from .models import ItemSpec

EXPIRY_RE = re.compile(r"^(\d{4})-(\d{2})$")


def _expiry_ok(expiry: str) -> bool:
    match = EXPIRY_RE.fullmatch(expiry or "")
    if not match:
        return False
    year, month = int(match.group(1)), int(match.group(2))
    current = date.today().year
    return 1 <= month <= 12 and (current - 1) <= year <= (current + 10)


def validate(item: ItemSpec) -> ItemSpec:
    issues: list[str] = list(item.issues)

    if not item.name or len(item.name.strip()) < 3:
        issues.append("name_missing")
    if not item.company or not item.company.strip():
        issues.append("company_missing")
    if not item.batch or len(item.batch.strip()) < 2:
        issues.append("batch_missing")
    if not _expiry_ok(item.expiry):
        issues.append("expiry_invalid")
    if item.cost <= 0:
        issues.append("cost_invalid")
    if item.mrp <= 0:
        issues.append("mrp_invalid")
    if item.cost > 0 and item.mrp > 0 and item.cost > item.mrp:
        issues.append("cost_gt_mrp")
    if item.match == "custom" and not item.catalog_id:
        issues.append("catalog_id_missing")

    # De-duplicate while preserving order.
    seen: set[str] = set()
    ordered: list[str] = []
    for issue in issues:
        if issue not in seen:
            seen.add(issue)
            ordered.append(issue)

    item.issues = ordered
    item.needs_review = len(ordered) > 0
    return item
