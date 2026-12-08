"""Bundled 3000-medicine catalog with canonical + fuzzy matching."""
from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

from rapidfuzz import fuzz, process

from .config import CATALOG_PATH, FUZZY_COMPANY_MIN, FUZZY_NAME_MIN
from .models import MatchResult
from .normalize import (
    canon_company,
    canon_name,
    canon_unit,
    custom_catalog_id,
    lookup_key,
)


@dataclass(frozen=True)
class CatalogRow:
    catalog_id: str
    name: str
    company: str
    unit: str
    cn: str
    cc: str
    cu: str


class Catalog:
    def __init__(self, path: str | Path = CATALOG_PATH):
        self.rows: list[CatalogRow] = []
        self._by_key: dict[str, CatalogRow] = {}
        self._by_name: dict[str, list[CatalogRow]] = {}
        self._names: list[str] = []
        self._cache: dict[str, MatchResult] = {}
        self._load(Path(path))

    def _load(self, path: Path) -> None:
        if not path.exists():
            return
        data = json.loads(path.read_text(encoding="utf-8"))
        items = data.get("items", []) if isinstance(data, dict) else data
        for raw in items:
            name = str(raw.get("name", "")).strip()
            company = str(raw.get("company", "")).strip()
            unit = str(raw.get("unit", "")).strip()
            cid = str(raw.get("catalog_id", "")).strip().upper()
            if not name or not cid:
                continue
            row = CatalogRow(
                catalog_id=cid,
                name=name,
                company=company,
                unit=unit,
                cn=canon_name(name),
                cc=canon_company(company),
                cu=canon_unit(unit),
            )
            self.rows.append(row)
            self._by_key.setdefault(lookup_key(name, company, unit), row)
            self._by_name.setdefault(row.cn, []).append(row)
        self._names = list(self._by_name.keys())

    @property
    def size(self) -> int:
        return len(self.rows)

    def match(self, name: str, company: str, unit: str) -> MatchResult:
        key = lookup_key(name, company, unit)
        cached = self._cache.get(key)
        if cached is not None:
            return cached

        # 1. Exact canonical triple.
        row = self._by_key.get(key)
        if row is not None:
            result = MatchResult("catalog", row.catalog_id, row.name, row.company, row.unit, 100.0)

        else:
            cn, cc, cu = canon_name(name), canon_company(company), canon_unit(unit)
            result = None

            # 2. Exact canonical name + unit, company optional.
            for cand in self._by_name.get(cn, []):
                if cand.cu != cu:
                    continue
                comp = 100.0 if not cc else fuzz.token_set_ratio(cc, cand.cc)
                if comp >= FUZZY_COMPANY_MIN:
                    result = MatchResult(
                        "catalog", cand.catalog_id, cand.name, cand.company, cand.unit, float(comp)
                    )
                    break

            # 3. Fuzzy name + unit + company.
            if result is None and cn and self._names:
                hit = process.extractOne(
                    cn,
                    self._names,
                    scorer=fuzz.token_set_ratio,
                    score_cutoff=FUZZY_NAME_MIN,
                )
                if hit:
                    cand_name, name_score, _ = hit
                    best: tuple[float, CatalogRow] | None = None
                    for cand in self._by_name.get(cand_name, []):
                        if cand.cu != cu:
                            continue
                        comp = 100.0 if not cc else fuzz.token_set_ratio(cc, cand.cc)
                        if comp < FUZZY_COMPANY_MIN:
                            continue
                        if best is None or comp > best[0]:
                            best = (comp, cand)
                    if best is not None:
                        result = MatchResult(
                            "catalog",
                            best[1].catalog_id,
                            best[1].name,
                            best[1].company,
                            best[1].unit,
                            float(name_score),
                        )

            # 4. Genuinely new item -> custom.
            if result is None:
                result = MatchResult(
                    "custom",
                    custom_catalog_id(name, company, unit),
                    name,
                    company,
                    unit,
                    0.0,
                )

        self._cache[key] = result
        return result
