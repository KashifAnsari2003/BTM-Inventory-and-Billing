"""Data models shared across the pipeline."""
from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class Word:
    text: str
    x0: float
    y0: float
    x1: float
    y1: float
    conf: float = 0.0

    @property
    def xc(self) -> float:
        return (self.x0 + self.x1) / 2.0

    @property
    def yc(self) -> float:
        return (self.y0 + self.y1) / 2.0

    @property
    def height(self) -> float:
        return max(1.0, self.y1 - self.y0)


@dataclass
class MatchResult:
    kind: str  # "catalog" | "custom"
    catalog_id: str
    name: str
    company: str
    unit: str
    score: float = 0.0


@dataclass
class ItemSpec:
    name: str
    company: str
    unit: str
    batch: str
    expiry: str  # YYYY-MM or ""
    mrp: float
    cost: float
    quantity: int | None = None
    stocked: bool = False
    lookup_key: str = ""
    match: str = "custom"
    catalog_id: str = ""
    details: dict = field(default_factory=dict)
    needs_review: bool = False
    issues: list[str] = field(default_factory=list)

    def to_dict(self) -> dict:
        return {
            "name": self.name,
            "company": self.company,
            "unit": self.unit,
            "batch": self.batch,
            "expiry": self.expiry,
            "mrp": round(float(self.mrp), 2),
            "cost": round(float(self.cost), 2),
            "quantity": self.quantity,
            "stocked": self.stocked,
            "lookup_key": self.lookup_key,
            "match": self.match,
            "catalog_id": self.catalog_id,
            "details": self.details,
            "needs_review": self.needs_review,
            "issues": self.issues,
        }
