"""Canonicalization shared by catalog lookup and custom-item creation.

The bundled catalog stores display strings like:
    name="Dolo 650 Tablet", company="Micro Labs Ltd", unit="Strip (15 pills)"

A bill may print:
    "DOLO 650", "MICRO LABS", "STRIP"

Hashing the raw strings would never match. We canonicalize both sides into a
stable lookup key. Display values stay untouched.
"""
from __future__ import annotations

import hashlib
import re

_NON_ALNUM = re.compile(r"[^A-Z0-9 ]+")
_SPACES = re.compile(r"\s+")
_LETTER_DIGIT = re.compile(r"(?<=[A-Z])(?=\d)|(?<=\d)(?=[A-Z])")

_DOSAGE_WORDS = {
    "TABLET", "TABLETS", "TAB", "TABS", "CAPSULE", "CAPSULES", "CAP", "CAPS",
    "SYRUP", "SYP", "SUSP", "SUSPENSION", "INJECTION", "INJ", "INJECTABLE",
    "CREAM", "GEL", "OINTMENT", "OINT", "DROPS", "DROP", "LOTION",
    "SOLUTION", "SOLN", "LIQUID", "LIQ", "SACHET", "POWDER", "OINT",
}

# Strength units are not part of the medicine's identity.
_STRENGTH_UNITS = {"MG", "MCG", "GM", "G", "ML", "IU", "MGML"}

_COMPANY_NOISE = {
    "LTD", "LIMITED", "PVT", "PRIVATE", "LLP", "INC", "CORP", "CORPORATION",
    "PHARMA", "PHARMACEUTICAL", "PHARMACEUTICALS", "PHARMACEUTICALS.",
}


def _clean(text: str) -> str:
    out = _NON_ALNUM.sub(" ", (text or "").upper())
    out = _SPACES.sub(" ", out).strip()
    # "AZUVAS20MG" -> "AZUVAS 20 MG" so it matches catalog "Azuvas 20 Tablet"
    return _LETTER_DIGIT.sub(" ", out)


def canon_name(name: str) -> str:
    tokens = [
        t
        for t in _clean(name).split(" ")
        if t and t not in _DOSAGE_WORDS and t not in _STRENGTH_UNITS
    ]
    return " ".join(tokens)


def canon_company(company: str) -> str:
    tokens = [t for t in _clean(company).split(" ") if t and t not in _COMPANY_NOISE]
    return " ".join(tokens)


def canon_unit(unit: str) -> str:
    u = _clean(unit)
    if not u:
        return "PIECE"
    if u.startswith("STRIP"):
        return "STRIP"
    if u.startswith("BOTTLE"):
        return "BOTTLE"
    if u.startswith("TUBE"):
        return "TUBE"
    if u.startswith("SACHET"):
        return "SACHET"
    if u.startswith("VIAL") or u.startswith("AMPOULE") or "INJ" in u:
        return "PIECE"
    if u.startswith("PACK"):
        return "PIECE"
    return "PIECE"


def lookup_key(name: str, company: str, unit: str) -> str:
    return f"{canon_name(name)}|{canon_company(company)}|{canon_unit(unit)}"


def custom_catalog_id(name: str, company: str, unit: str) -> str:
    raw = lookup_key(name, company, unit).encode("utf-8")
    return hashlib.sha256(raw).hexdigest()[:16].upper()
