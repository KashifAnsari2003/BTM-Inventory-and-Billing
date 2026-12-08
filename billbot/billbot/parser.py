"""Turn OCR words into bill line items.

Quantity is intentionally not extracted: the output always keeps
quantity=null / stocked=false. We only need immutable batch data.
"""
from __future__ import annotations

import re
from datetime import date

from rapidfuzz import fuzz

from .models import ItemSpec, Word

# --------------------------------------------------------------------------- #
# Header vocabulary
# --------------------------------------------------------------------------- #
HEADER_ALIASES: dict[str, list[str]] = {
    "name": [
        "ITEM", "ITEMS", "ITEM NAME", "PRODUCT", "PRODUCT NAME", "DESCRIPTION",
        "PARTICULARS", "MEDICINE", "MEDICINE NAME", "DRUG", "DRUG NAME",
        "PARTICULAR", "ITEM DESCRIPTION", "PRODUCT DESCRIPTION", "NAME",
    ],
    "company": [
        "MFG", "MFR", "MFC", "MANUF", "MANUFACTURER", "COMP", "COMPANY",
        "COMPANY NAME", "CO", "FIRM", "MFG NAME", "MFG BY",
    ],
    "batch": [
        "BATCH", "BATCH NO", "BATCH NUMBER", "BATCH CODE", "BT NO", "BTCH",
        "B NO", "B.NO", "BNO", "LOT", "LOT NO",
    ],
    "expiry": [
        "EXP", "EXPIRY", "EXPIRY DATE", "EXPIRATION", "EXP DATE", "EXPDT",
        "USE BEFORE", "USEBEFORE", "DUE DATE", "DUE",
    ],
    "qty": ["QTY", "QNTY", "QUANTITY", "QT", "QTY FR"],
    "free": ["FREE", "FREE QTY", "FREE QNTY", "FR", "FREE.", "F.QTY"],
    "rate": [
        "RATE", "RATE RS", "PURCHASE RATE", "PUR RATE", "COST", "COST RATE",
        "PTR", "UNIT RATE", "BASIC RATE", "P RATE", "P.RATE", "PRICE",
        "UNIT PRICE",
    ],
    "mrp": [
        "MRP", "M R P", "M.R.P", "MRP RS", "RETAIL PRICE", "MARKED RETAIL PRICE",
        "MAX RETAIL PRICE", "MAXIMUM RETAIL PRICE",
    ],
    "amount": ["AMOUNT", "AMT", "NET AMOUNT", "NETAMT", "NET AMT", "TOTAL", "VALUE"],
    "pack": ["PACK", "PACKING", "PACK SIZE", "PKT", "PKD"],
}

FOOTER_RE = re.compile(
    r"\b(grand|net\s*amount|net\s*amt|total|tot\b|tot\s*qty|payable|taxable|cgst|sgst|"
    r"igst|round\s*off|in\s*words|sub\s*total|subtotal|for\s*order|call\s*on|"
    r"phone|mobile|cash\s*disc|gst\s*%)",
    re.IGNORECASE,
)
BOILER_RE = re.compile(
    r"\b(gstin|pan|phone|mobile|mob|fssai|address|tax\s*invoice|cash\s*memo|"
    r"bill\s*no|invoice\s*no|inv\s*no|dl\s*no|d\.l\.no|lic|licence|license|"
    r"reverse\s*charge|bank|ifsc|terms|state\s*code|pin\s*code)",
    re.IGNORECASE,
)
PHONE_RE = re.compile(r"\d{10,}")

DATE_RE = re.compile(r"^(\d{1,2})[/\-.](\d{2}|\d{4})$")
DATE_RE_LONG = re.compile(r"^(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2}|\d{4})$")
DATE_RE_ISO = re.compile(r"^(\d{4})[/\-.](\d{1,2})$")
DATE_RE_MON = re.compile(
    r"^("
    r"JAN(?:UARY)?|FEB(?:RUARY)?|MAR(?:CH)?|APR(?:IL)?|MAY|"
    r"JUN(?:E)?|JUL(?:Y)?|AUG(?:UST)?|SEP(?:T(?:EMBER)?)?|"
    r"OCT(?:OBER)?|NOV(?:EMBER)?|DEC(?:EMBER)?"
    r")[/\-.]?(\d{2}|\d{4})$"
)

BATCH_RE = re.compile(r"^[A-Z]{1,4}\d{2,}[A-Z0-9]{0,6}$")
STRICT_BATCH_RE = re.compile(r"^[A-Z0-9]{3,14}$")
HSN_RE = re.compile(r"^\d{6,8}$")
INT_RE = re.compile(r"^\d{1,4}$")

# Inline left-side blocks: "[SR] [HSN] [COMP] [NAME ...]" merged by OCR.
SR_RE = re.compile(r"^R\d[A-Z0-9]{0,4}$")
HSN_INLINE_RE = re.compile(r"^[A-Z]?\d{4,9}[A-Z]{0,4}$")
HSN_COMP_INLINE_RE = re.compile(r"^([A-Z]?\d{4,9})([A-Z]{2,6})$")

# Bare integers that are almost always GST percentages, never a purchase rate.
GST_LIKE_VALUES = {3.0, 4.0, 5.0, 6.0, 12.0, 18.0, 28.0}

PACK_PILL_RE = re.compile(r"(\d{1,2})\s*['\u2019]?\s*(?:TAB|TABS|CAP|CAPS|PILL|PILLS|S|T)\b", re.I)
PACK_ML_RE = re.compile(r"(\d+(?:\.\d+)?)\s*ML\b", re.I)
PACK_G_RE = re.compile(r"(\d+(?:\.\d+)?)\s*(?:GM|G)\b", re.I)

DOSAGE_WORDS = {
    "TAB", "TABS", "TABLET", "TABLETS", "CAP", "CAPS", "CAPSULE", "CAPSULES",
    "SYP", "SYRUP", "SUSP", "SUSPENSION", "INJ", "INJECTION", "OINT",
    "OINTMENT", "CREAM", "GEL", "DROPS", "DROP", "LOTION", "SOLUTION", "SOLN",
    "LIQUID", "LIQ", "SACHET", "POWDER",
}

NON_BATCH_WORDS = DOSAGE_WORDS | {
    "STRIP", "BOTTLE", "TUBE", "VIAL", "AMPOULE", "PACK", "MRP", "BATCH",
    "EXPIRY", "DATE", "AMOUNT", "HSN", "MFG", "PACK", "ITEM", "PRODUCT",
    "MG", "MCG", "GM", "ML", "IU", "FREE", "QTY", "RATE", "BRANCH",
    "GOODS", "TOTAL", "NET", "GROSS", "DISCOUNT", "TAX", "TAXABLE",
    "CGST", "SGST", "IGST", "CASH", "SOLD", "TAKEN",
}

MFG_CODES = {
    "GSK", "SUN", "CIPLA", "ALEMBIC", "MICRO", "MANKIND", "ABBOTT", "ZYDUS",
    "TORRENT", "LUPIN", "GLENMARK", "INTAS", "CADILA", "ALKEM", "IPCA",
    "MACLEODS", "PFIZER", "SANOFI", "ARISTO", "DRREDDY", "JNJ", "USV",
    "HETERO", "AUROBINDO", "NATCO", "WOCKHARDT", "AJANTA", "FDC", "BLUE",
}

MFG_ALIASES = {
    "MAN": "MANKIND", "ZYD": "ZYDUS", "CIP": "CIPLA", "ABB": "ABBOTT",
    "TOR": "TORRENT", "LUP": "LUPIN", "GLN": "GLENMARK", "ALK": "ALKEM",
    "AZK": "ALEMBIC", "ANE": "ALEMBIC", "MIC": "MICRO", "SUN": "SUN",
}
MFG_RE = re.compile(r"^[A-Z][A-Z.\-]{1,8}$")


# --------------------------------------------------------------------------- #
# Small helpers
# --------------------------------------------------------------------------- #
def _clean_token(text: str) -> str:
    return text.strip().strip("|:;!{}[]()~_\u2014\u2013.,/'\"* ").upper()


def _norm_header(text: str) -> str:
    out = re.sub(r"[^A-Z0-9 ]+", " ", text.upper())
    return re.sub(r"\s+", " ", out).strip()


def _is_pack(text: str) -> bool:
    return bool(
        PACK_PILL_RE.fullmatch(text)
        or PACK_ML_RE.fullmatch(text)
        or PACK_G_RE.fullmatch(text)
    )


def _is_date(text: str) -> bool:
    return bool(
        DATE_RE.fullmatch(text)
        or DATE_RE_LONG.fullmatch(text)
        or DATE_RE_ISO.fullmatch(text)
        or DATE_RE_MON.fullmatch(text)
    )


def _batch_like(text: str) -> bool:
    return bool(BATCH_RE.fullmatch(text))


MONTHS = {
    "JAN": 1, "JANUARY": 1, "FEB": 2, "FEBRUARY": 2, "MAR": 3, "MARCH": 3,
    "APR": 4, "APRIL": 4, "MAY": 5, "JUN": 6, "JUNE": 6, "JUL": 7, "JULY": 7,
    "AUG": 8, "AUGUST": 8, "SEP": 9, "SEPT": 9, "SEPTEMBER": 9, "OCT": 10,
    "OCTOBER": 10, "NOV": 11, "NOVEMBER": 11, "DEC": 12, "DECEMBER": 12,
}


def _valid_month_year(month: int, year: int) -> str:
    if not 1 <= month <= 12:
        return ""
    current = date.today().year
    if not (current - 1 <= year <= current + 10):
        return ""
    return f"{year:04d}-{month:02d}"


def normalize_expiry(text: str) -> str:
    t = re.sub(r"\s+", "", text.upper())
    t = t.replace("EXP", "").replace("E:", "").replace(":", "")
    t = t.strip(".-/")

    m = DATE_RE.fullmatch(t)
    if m:
        month, year = int(m.group(1)), int(m.group(2))
        if year < 100:
            year += 2000
        return _valid_month_year(month, year)

    m = DATE_RE_LONG.fullmatch(t)
    if m:
        first, second, year = int(m.group(1)), int(m.group(2)), int(m.group(3))
        if year < 100:
            year += 2000
        month = second if first <= 12 else second
        if first > 12:
            month = second
        return _valid_month_year(month, year)

    m = DATE_RE_ISO.fullmatch(t)
    if m:
        return _valid_month_year(int(m.group(2)), int(m.group(1)))

    m = DATE_RE_MON.fullmatch(t)
    if m:
        month = MONTHS.get(m.group(1))
        year = int(m.group(2))
        if year < 100:
            year += 2000
        if month:
            return _valid_month_year(month, year)

    return ""


# --------------------------------------------------------------------------- #
# Row reconstruction
# --------------------------------------------------------------------------- #
def _median(values: list[float]) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    mid = len(ordered) // 2
    if len(ordered) % 2 == 1:
        return ordered[mid]
    return (ordered[mid - 1] + ordered[mid]) / 2.0


def _looks_like_comp_code(token: str) -> bool:
    compact = re.sub(r"[^A-Z0-9.]", "", token.upper())
    if not compact or HSN_RE.fullmatch(compact):
        return False
    if compact in MFG_CODES or compact in MFG_ALIASES:
        return True
    # Short company codes on invoices: JB, ABBO, CENT, NICK, Z.SHE etc.
    return bool(re.fullmatch(r"[A-Z]{2,6}(?:\.[A-Z]{1,4})?", compact))


def _split_crowded_row(row: list[Word], line_height: float) -> list[list[Word]]:
    """Split a merged row that clearly contains two different medicines."""
    if len(row) < 4:
        return [row]

    def codes(predicate) -> list[tuple[float, str]]:
        found: list[tuple[float, str]] = []
        for word in row:
            token = _clean_token(word.text).replace(" ", "")
            if predicate(token):
                found.append((word.xc, token))
        found.sort()
        return found

    markers: list[float] = []
    hsn = codes(lambda t: bool(re.match(r"^[A-Z]?\d{4,8}[A-Z]{0,3}$", t)))
    if len({token for _, token in hsn}) >= 2:
        markers.extend(x for x, _ in hsn)

    mfg = codes(lambda t: t in MFG_CODES or t in MFG_ALIASES or _looks_like_comp_code(t))
    if len({token for _, token in mfg}) >= 2:
        markers.extend(x for x, _ in mfg)

    # Do not split on batch-looking tokens. A normal row contains a manufacturer
    # code (e.g. F3H) and a batch (e.g. ROS2T6003); those are not two rows.
    if len(markers) < 2:
        return [row]
    markers.sort()
    gap_threshold = max(90.0, line_height * 3.0)
    split_at: float | None = None
    for left, right in zip(markers, markers[1:]):
        if right - left >= gap_threshold:
            split_at = (left + right) / 2.0
            break
    if split_at is None:
        return [row]
    left_row = [w for w in row if w.xc <= split_at]
    right_row = [w for w in row if w.xc > split_at]
    if len(left_row) < 2 or len(right_row) < 2:
        return [row]

    def has_name(words_half: list[Word]) -> bool:
        for word in words_half:
            for token in _name_tokens(word):
                if _looks_like_word(token):
                    return True
        return False

    # A genuine double row has a medicine name on both sides. Without this
    # guard a normal row is split at the HSN/batch columns (e.g. HSN "3306"
    # and numeric batch "326041" look like two HSN values).
    if not (has_name(left_row) and has_name(right_row)):
        return [row]
    return [left_row, right_row]


def _estimate_skew(words: list[Word], line_height: float) -> float:
    """Find the page rotation that best collapses words into shared lines.

    Row grouping cannot be trusted before deskewing (a rotated row spreads over
    ~50px and merges with its neighbours), so vote over candidate slopes: the
    correct rotation packs the most words into the fewest y bins.
    """
    if len(words) < 10:
        return 0.0
    bin_px = max(4.0, line_height * 0.45)
    best_slope, best_score = 0.0, -1
    # ~0.1 degree resolution over +/- 8.5 degrees; phone scans are far inside.
    for step in range(-150, 151, 2):
        slope = step / 1000.0
        buckets: dict[int, int] = {}
        for word in words:
            key = round((word.yc - slope * word.xc) / bin_px)
            buckets[key] = buckets.get(key, 0) + 1
        score = sum(count * count for count in buckets.values())
        if score > best_score or (
            score == best_score and abs(slope) < abs(best_slope)
        ):
            best_slope, best_score = slope, score
    return best_slope


def _group_rows_by(
    words: list[Word], slope: float, threshold: float
) -> list[list[Word]]:
    # Deskew: subtract slope*x so one physical invoice line has one y value even
    # when the page is rotated. Without this, a 2 degree scan spreads a single
    # row over ~50px and makes any y-threshold merge neighbouring medicines.
    ordered = sorted(words, key=lambda w: (w.yc - slope * w.xc, w.xc))
    rows: list[list[Word]] = []
    current = [ordered[0]]
    for word in ordered[1:]:
        anchor = _median([w.yc - slope * w.xc for w in current])
        if abs((word.yc - slope * word.xc) - anchor) <= threshold:
            current.append(word)
        else:
            rows.append(sorted(current, key=lambda w: w.xc))
            current = [word]
    rows.append(sorted(current, key=lambda w: w.xc))
    return rows


def group_rows(words: list[Word], debug: dict | None = None) -> list[list[Word]]:
    if not words:
        return []
    heights = [w.height for w in words if w.height > 0]
    line_height = _median(heights)
    # Median line height (not mean); tight enough to keep adjacent invoice rows
    # apart after the page skew has been removed.
    threshold = max(6.0, line_height * 0.55)

    # Estimate rotation from all words, then group on the deskewed y coordinate.
    skew = _estimate_skew(words, line_height)
    rows = _group_rows_by(words, skew, threshold)

    split_rows: list[list[Word]] = []
    for row in rows:
        height = _median([w.height for w in row]) or line_height
        split_rows.extend(_split_crowded_row(row, height))
    if debug is not None:
        debug["line_height_median"] = round(line_height, 2)
        debug["row_y_threshold"] = round(threshold, 2)
        debug["skew_slope"] = round(skew, 4)
        debug["deskew_applied"] = abs(skew) > 0.002
        debug["raw_row_groups"] = len(rows)
        debug["row_groups_after_split"] = len(split_rows)
    return split_rows


def _header_field(text: str) -> tuple[str | None, int]:
    norm = _norm_header(text)
    if not norm:
        return None, 0
    best_field, best_score = None, 0
    compact = norm.replace(" ", "")
    for field, aliases in HEADER_ALIASES.items():
        for alias in aliases:
            a = _norm_header(alias)
            if not a:
                continue
            ac = a.replace(" ", "")
            if norm == a or compact == ac:
                score = 100
            elif norm.startswith(a + " ") or norm.endswith(" " + a) or a in norm.split(" "):
                score = 90
            else:
                score = int(fuzz.ratio(compact, ac))
                if score < 85:
                    score = 0
            if score > best_score:
                best_field, best_score = field, score
    return best_field, best_score


class ColumnMap(dict[str, float]):
    """Header x centres plus tight per-column bands (header bbox + padding)."""

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.bands: dict[str, tuple[float, float]] = {}

    def copy(self) -> "ColumnMap":
        out = ColumnMap(self)
        out.bands = dict(self.bands)
        return out


def _column_band(word: Word) -> tuple[float, float]:
    token = _clean_token(word.text) or word.text.strip()
    char_width = max(4.0, (word.x1 - word.x0) / max(len(token), 1))
    # The header bbox plus one character of slack on both sides. This is much
    # tighter than the old midpoint-between-headers rule.
    pad = max(5.0, char_width)
    return (word.x0 - pad, word.x1 + pad)


def _merge_columns(target: ColumnMap, source: ColumnMap) -> None:
    for key, value in source.items():
        if key not in target:
            target[key] = value
            band = source.bands.get(key)
            if band is not None:
                target.bands[key] = band


def _collect_header_cols(row: list[Word]) -> ColumnMap:
    cols = ColumnMap()
    for word in row:
        raw = (word.text or "").strip()
        parts = [p for p in re.split(r"[\s|/]+", raw) if p]
        # OCR sometimes merges headers into one token: "COMP ITEM NAME".
        # Map known single-token aliases from inside the merged token first.
        if len(parts) > 1:
            claimed: set[str] = set()
            for part in parts:
                field, score = _header_field(part)
                if field and score >= 90 and field not in cols and field not in claimed:
                    cols[field] = word.xc
                    cols.bands[field] = _column_band(word)
                    claimed.add(field)
            # A merged "ITEM NAME"/"PRODUCT NAME" style token should still anchor name.
            if "name" not in cols:
                joined = " ".join(parts)
                field, score = _header_field(joined)
                if field == "name" and score >= 85:
                    cols["name"] = word.xc
                    cols.bands["name"] = _column_band(word)
            # If COMP and NAME were merged into one OCR word, split the band so
            # company stays left and name starts after it.
            if "company" in claimed and "name" in cols and cols.get("company") == cols.get("name"):
                left, right = _column_band(word)
                mid = left + (right - left) * 0.35
                cols["company"] = (left + mid) / 2.0
                cols.bands["company"] = (left, mid)
                cols["name"] = (mid + right) / 2.0
                cols.bands["name"] = (mid, right)
            continue

        field, score = _header_field(raw)
        if field and score >= 85 and field not in cols:
            cols[field] = word.xc
            cols.bands[field] = _column_band(word)
    return cols


def find_header(rows: list[list[Word]]) -> tuple[int, ColumnMap]:
    best_index, best_cols = -1, ColumnMap()
    for index, row in enumerate(rows):
        current_cols = _collect_header_cols(row)
        cols = current_cols.copy()
        used_next = False
        # A real header line has at least 2 recognised fields. One stray word
        # such as "DUE DATE" above the table must not become a header.
        if len(current_cols) >= 2:
            # Headers are sometimes split above and below the first header line.
            if index > 0:
                prev_cols = _collect_header_cols(rows[index - 1])
                if len(prev_cols) >= 2:
                    _merge_columns(cols, prev_cols)
            # Some invoices split headers across 2 lines. Merge adjacent header-like
            # rows so name/rate/mrp land in the same column map.
            if index + 1 < len(rows):
                next_cols = _collect_header_cols(rows[index + 1])
                if len(next_cols) >= 2:
                    _merge_columns(cols, next_cols)
                    used_next = True
        has_price = any(k in cols for k in ("rate", "mrp", "amount"))
        if len(cols) >= 3 and has_price and len(cols) > len(best_cols):
            # Guard against a bogus "name" column that is actually a price cell.
            price_x = [cols[key] for key in ("rate", "mrp") if key in cols]
            if "name" in cols and price_x and cols["name"] >= min(price_x):
                cols.pop("name", None)
                cols.bands.pop("name", None)
            best_index = index + 1 if used_next else index
            best_cols = cols
    return best_index, best_cols


def _is_header_row(row: list[Word]) -> bool:
    hits = 0
    for word in row:
        field, score = _header_field(word.text)
        if field and score >= 85:
            hits += 1
    return hits >= 3


# --------------------------------------------------------------------------- #
# Field extraction
# --------------------------------------------------------------------------- #
def _band_bounds(
    cols: dict[str, float], key: str, tight: bool = False
) -> tuple[float, float]:
    x = cols.get(key)
    if x is None:
        return float("-inf"), float("inf")
    if tight:
        bands = getattr(cols, "bands", {})
        band = bands.get(key)
        if band is not None:
            return band
    left = max([v for v in cols.values() if v < x], default=None)
    right = min([v for v in cols.values() if v > x], default=None)
    lo = (left + x) / 2.0 if left is not None else x - 260
    hi = (x + right) / 2.0 if right is not None else x + 260
    return lo, hi


def _strip_dosage(name: str) -> str:
    parts = name.split()
    while parts and parts[-1].upper() in DOSAGE_WORDS:
        parts.pop()
    return " ".join(parts)


def _looks_like_word(token: str) -> bool:
    """Reject pure codes (HSN/MFG/pack) but accept names with digits.

    Examples: CTD-TAM6.25/40/5, TELVASH40/12.5MGTAB and B12-like names.
    """
    if not re.search(r"[A-Z]", token):
        return False
    if token in NON_BATCH_WORDS:
        return False
    if HSN_RE.fullmatch(token):
        return False
    if DATE_RE.fullmatch(token) or DATE_RE_LONG.fullmatch(token):
        return False
    if _is_pack(token):
        return False
    letters = re.sub(r"[^A-Z]", "", token)
    digits = re.sub(r"\D", "", token)
    # Pure short manufacturer codes like ZSHE/IPC are not a medicine name.
    if MFG_RE.fullmatch(token) and len(token) <= 6 and not digits:
        return False
    # Keep a leading HSN as a name anchor when OCR printed it before the product
    # name and the header band missed the name column.
    if len(letters) < 2:
        return False
    if digits and len(digits) > len(letters) + 2:
        return False
    return True


# HSN(8 digits) is often glued to the manufacturer code and the name, e.g.
# "30049099AZK AZUVAS 20MG" or "30049099ANESWITGLIM-M...".
_HSN_PREFIX_RE = re.compile(r"^[A-Z]?\d{8}[A-Z]{0,3}")


def _name_tokens(word: Word) -> list[str]:
    tokens: list[str] = []
    for part in word.text.split():
        token = _clean_token(part)
        if not token:
            continue
        if HSN_RE.fullmatch(token):
            continue
        # Some rows glue HSN+name as one token: 3004KAYAMCHURNANO
        token = re.sub(r"^\d{4,8}(?=[A-Z])", "", token)
        stripped = _HSN_PREFIX_RE.sub("", token)
        if stripped:
            stripped = re.sub(r"^\d{4,8}(?=[A-Z])", "", stripped)
            if stripped and not HSN_RE.fullmatch(stripped):
                tokens.append(stripped)
    return tokens


def _split_inline_left(text: str) -> tuple[list[str], str, list[str]]:
    """Split an OCR-merged left block: ``[SR] [HSN] [COMP] [NAME ...]``.

    Returns ``(hsn_tokens, comp_token, name_tokens)``. For an ordinary multi-word
    medicine name it returns ``([], "", <all tokens>)``.
    """
    tokens = [token for token in re.split(r"\s+", text.strip()) if token]
    if len(tokens) < 2:
        return [], "", tokens
    index = 0
    if SR_RE.fullmatch(tokens[index]):
        index += 1
    hsn: list[str] = []
    comp = ""
    while index < len(tokens) and HSN_INLINE_RE.fullmatch(tokens[index]):
        glued = HSN_COMP_INLINE_RE.fullmatch(tokens[index])
        if glued:
            hsn.append(glued.group(1))
            comp = glued.group(2)
        else:
            hsn.append(tokens[index])
        index += 1
    if not comp and index < len(tokens) and re.fullmatch(r"[A-Z]{2,6}", tokens[index]):
        # A bare short company code is only a company when a real name follows.
        following = tokens[index + 1 :]
        if following and any(
            re.search(r"\d", token) or len(token) > 6 or token in DOSAGE_WORDS
            for token in following
        ):
            comp = tokens[index]
            index += 1
    return hsn, comp, tokens[index:]


def extract_name(row: list[Word], cols: dict[str, float]) -> str:
    lo, hi = _band_bounds(cols, "name")
    comp_lo, comp_hi = _band_bounds(cols, "company", tight=True)
    name_x = cols.get("name")
    comp_x = cols.get("company")
    # Only push name start past company when company is actually left of name.
    if comp_hi != float("inf") and name_x is not None and comp_x is not None and comp_x < name_x:
        lo = max(lo, comp_hi + 2.0)
    band = [
        w
        for w in row
        if lo <= w.xc <= hi or (w.x0 <= hi and w.x1 >= lo)
    ]
    if not band:
        band = [w for w in row if lo <= w.xc <= hi or (name_x is None and comp_x is None)]

    batch_x = cols.get("batch")
    batch_lo, batch_hi = _band_bounds(cols, "batch", tight=True)

    def near_batch_column(word: Word) -> bool:
        if batch_x is None or batch_lo == float("-inf"):
            return False
        return batch_lo <= word.xc <= batch_hi or abs(word.xc - batch_x) <= 150.0

    tokens: list[str] = []
    for word in sorted(band, key=lambda w: w.xc):
        inline = _split_inline_left(word.text) if " " in word.text.strip() else None
        merged_left_block = bool(inline and (inline[0] or inline[1]))
        if merged_left_block:
            word_tokens = list(inline[2]) if inline else []
        else:
            # Never pull company-band tokens into the medicine name.
            if comp_hi != float("inf") and comp_lo <= word.xc <= comp_hi:
                continue
            word_tokens = _name_tokens(word)
        for token in word_tokens:
            if MFG_RE.fullmatch(token) and len(token) <= 6 and not re.search(r"\d", token):
                continue
            if _is_date(token) or _is_pack(token):
                if tokens:
                    break
                continue
            if _is_batch_like(token) and near_batch_column(word):
                if tokens:
                    break
                continue
            if HSN_RE.fullmatch(token):
                if tokens:
                    break
                continue
            if re.fullmatch(r"\d{1,4}", token):
                if tokens:
                    tokens.append(token)
                continue
            if re.search(r"[A-Z]", token):
                tokens.append(token)
        else:
            continue
        break

    start = next((i for i, token in enumerate(tokens) if _looks_like_word(token)), None)
    if start is None:
        # Rare but valid: a bare short name such as "B12".
        if len(tokens) == 1 and re.fullmatch(r"[A-Z]\d{1,3}", tokens[0]):
            start = 0
        else:
            return ""
    tokens = tokens[start:]

    name = re.sub(r"\s+", " ", " ".join(tokens)).strip(" -.,/")
    # Drop a pack suffix that lost its separator, e.g. "TABS(15".
    name = re.sub(r"\(.*$", "", name).strip(" -.,/")
    return _strip_dosage(name)


def _is_batch_like(token: str) -> bool:
    compact = re.sub(r"[-./ ]", "", token.upper())
    if len(compact) < 4:
        return False
    has_letter = bool(re.search(r"[A-Z]", compact))
    has_digit = bool(re.search(r"\d", compact))
    if not (has_letter and has_digit):
        return False
    # Strong batch shapes used on invoices; avoid classifying long medicine
    # names (e.g. VERTINET8MGTAB) as batch during name extraction.
    if re.fullmatch(r"[A-Z]{1,4}-?\d{2,8}[A-Z]{0,3}", token.upper()):
        return True
    if re.fullmatch(r"\d{4,10}[A-Z]{0,3}", compact):
        return True
    if re.fullmatch(r"[A-Z]{2,6}\d{2,8}", compact) and len(compact) <= 12:
        return True
    return False


def extract_batch(
    row: list[Word],
    cols: dict[str, float],
    span: float,
    debug_out: dict | None = None,
) -> str:
    batch_x = cols.get("batch")
    tolerance = max(90.0, span * 0.12)
    band_lo, band_hi = _band_bounds(cols, "batch", tight=True)
    if debug_out is not None:
        debug_out["batch_band"] = [
            word.text for word in row if band_lo <= word.xc <= band_hi
        ]

    # Bands of the numeric columns that must never be mistaken for a batch.
    forbidden: list[tuple[float, float]] = []
    for key in ("free", "rate", "mrp", "amount", "expiry"):
        if key not in cols:
            continue
        lo, hi = _band_bounds(cols, key, tight=True)
        if lo != float("-inf"):
            forbidden.append((lo, hi))

    def normalize_batch(token: str) -> str:
        token = _clean_token(token).replace(" ", "")
        # Keep internal hyphens so "PSG-484" stays readable.
        return token.strip("-./")

    def usable(token: str) -> bool:
        compact = re.sub(r"[-./ ]", "", token)
        if not compact or len(compact) < 4:
            return False
        if _is_date(token) or _is_pack(token):
            return False
        if token in NON_BATCH_WORDS or compact in NON_BATCH_WORDS:
            return False
        if not re.fullmatch(r"[A-Z0-9]{4,14}", compact):
            return False
        return bool(re.search(r"[A-Z]", compact) or re.search(r"\d", compact))

    def is_batch_token(token: str, *, in_band: bool) -> bool:
        compact = re.sub(r"[-./ ]", "", token)
        # Short numeric batches such as "01", "093", "513" are real invoice
        # values, but only trust them inside the tight Batch header band.
        if in_band and re.fullmatch(r"\d{2,3}", compact):
            return True
        if not usable(token):
            return False
        has_letter = bool(re.search(r"[A-Z]", compact))
        has_digit = bool(re.search(r"\d", compact))
        if in_band:
            # In the Batch band, allow 5-10 digit batches (26309/74466) and
            # mixed codes (KYT0286, PSG-484, 260QS059).
            if has_letter and has_digit and 4 <= len(compact) <= 14:
                return True
            if has_digit and 5 <= len(compact) <= 10:
                return True
            return False
        # Recovery outside the band: require a strong batch shape.
        if BATCH_RE.fullmatch(compact):
            return True
        if has_letter and has_digit and 4 <= len(compact) <= 14:
            # PSG-484, LKS-55, KYT0286, 260QS059
            if re.fullmatch(r"[A-Z]{1,6}-?\d{1,8}[A-Z0-9]{0,4}", token):
                return True
            if re.fullmatch(r"\d{3,10}[A-Z]{1,4}", compact):
                return True
        return False

    # Pass 1: only tokens that fall inside the tight Batch header band.
    candidates: list[tuple[float, str]] = []
    if batch_x is not None:
        for word in row:
            token = normalize_batch(word.text)
            if not token:
                continue
            if not (band_lo <= word.xc <= band_hi):
                continue
            if not is_batch_token(token, in_band=True):
                continue
            compact = token.replace("-", "").replace(".", "")
            if not re.fullmatch(r"\d{2,3}", compact):
                if HSN_RE.fullmatch(compact) and not re.search(r"[A-Z]", compact):
                    # A pure HSN-like number can still be a numeric batch when inside the
                    # batch band; allow only 5-10 digits (HSN is usually 8 but appears in HSN column).
                    if not (5 <= len(compact) <= 10):
                        continue
            candidates.append((abs(word.xc - batch_x), token.replace(".", "").upper()))

    # Pass 2: high-confidence recovery when the Batch band is empty.
    if not candidates:
        for word in row:
            token = normalize_batch(word.text)
            if not token:
                continue
            compact = token.replace("-", "").replace(".", "").replace("/", "")
            has_letter = bool(re.search(r"[A-Z]", compact))
            has_digit = bool(re.search(r"\d", compact))
            if not is_batch_token(token, in_band=False):
                continue
            if not has_letter and (batch_x is None or len(compact) < 5):
                continue
            if any(lo <= word.xc <= hi for lo, hi in forbidden):
                continue
            if batch_x is not None and abs(word.xc - batch_x) > tolerance:
                continue
            distance = abs(word.xc - batch_x) if batch_x is not None else 0.0
            candidates.append((distance, token.replace(".", "").upper()))

    if not candidates:
        return ""
    candidates.sort(key=lambda item: (item[0], -len(item[1])))
    return candidates[0][1]


def extract_expiry(row: list[Word], cols: dict[str, float], span: float) -> str:
    expiry_x = cols.get("expiry")
    tolerance = max(90.0, span * 0.12)
    band_lo, band_hi = _band_bounds(cols, "expiry", tight=True)
    candidates: list[tuple[float, str]] = []
    for word in row:
        token = _clean_token(word.text)
        normalized = normalize_expiry(token)
        if not normalized:
            continue
        if expiry_x is not None:
            distance = abs(word.xc - expiry_x)
            in_band = band_lo <= word.xc <= band_hi
            if not in_band and distance > tolerance:
                continue
        else:
            distance = 0.0
        candidates.append((distance, normalized))
    if not candidates:
        return ""
    candidates.sort(key=lambda item: item[0])
    return candidates[0][1]


def extract_pack(row: list[Word]) -> str:
    text = " ".join(w.text for w in row).upper()
    match = PACK_PILL_RE.search(text)
    if match:
        return f"Strip ({int(match.group(1))} pills)"
    match = PACK_ML_RE.search(text)
    if match:
        return f"Bottle ({match.group(1)} ml)"
    match = PACK_G_RE.search(text)
    if match:
        if any(k in text for k in ("CREAM", "GEL", "OINT", "LOTION")):
            return f"Tube ({match.group(1)} g)"
        return f"Pack ({match.group(1)})"
    return ""


def extract_company(row: list[Word], cols: dict[str, float], name: str, span: float) -> str:
    company_x = cols.get("company")
    name_x = cols.get("name")
    name_upper = name.upper()
    tolerance = max(80.0, span * 0.12)
    if company_x is not None and name_x is not None:
        tolerance = min(tolerance, max(60.0, abs(name_x - company_x) * 0.55))

    def normalize_company_token(token: str) -> str:
        token = _clean_token(token).replace(" ", "")
        if not token:
            return ""
        # Handle glued HSN+COMP like 30049069EXC / 130049067SAN.
        m = re.match(r"^[A-Z]?\d{6,9}([A-Z]{2,6})$", token)
        if m:
            token = m.group(1)
        if token in MFG_ALIASES:
            return MFG_ALIASES[token]
        return token

    pieces: list[tuple[float, str]] = []
    for word in row:
        raw = _clean_token(word.text)
        inline = _split_inline_left(word.text) if " " in raw else None
        inline_comp = inline[1] if inline else ""
        candidates = [inline_comp] if inline_comp else []
        candidates.append(normalize_company_token(raw))
        for token in candidates:
            if not token or not re.search(r"[A-Z]", token):
                continue
            if _is_date(token) or _is_pack(token) or _is_batch_like(token):
                continue
            if HSN_RE.fullmatch(token) or HSN_RE.fullmatch(re.sub(r"[^A-Z0-9]", "", raw)):
                continue
            if token in name_upper or raw in name_upper:
                continue
            if company_x is not None:
                distance = abs(word.xc - company_x)
                if distance > tolerance:
                    continue
            else:
                distance = 0.0
            pieces.append((distance, token))

    if pieces:
        pieces.sort(key=lambda item: item[0])
        # Prefer known/short comp codes when present.
        for _d, token in pieces:
            if token in MFG_CODES or token in MFG_ALIASES or _looks_like_comp_code(token):
                return token
        joined = re.sub(r"\s+", " ", " ".join(p[1] for p in pieces)).strip()
        if joined in MFG_ALIASES:
            return MFG_ALIASES[joined]
        # Without a company header we only trust known manufacturer codes.
        # Anything else is usually a pack size or a column artefact.
        if company_x is not None and _looks_like_comp_code(joined):
            return joined
        if company_x is not None and len(joined) <= 12:
            return joined

    # Fallback: known manufacturer code anywhere on the row.
    for word in row:
        token = normalize_company_token(word.text)
        if token in MFG_ALIASES:
            return MFG_ALIASES[token]
        if token in MFG_CODES:
            return token
    return ""


def _name_baseline(row: list[Word], cols: dict[str, float]) -> float:
    """Y centre of the medicine-name cell; prices must share this baseline."""
    lo, hi = _band_bounds(cols, "name")
    ys: list[float] = []
    for word in row:
        if not (lo <= word.xc <= hi):
            continue
        token = _clean_token(word.text)
        if not re.search(r"[A-Z]", token):
            continue
        if _is_date(token) or _is_pack(token) or HSN_RE.fullmatch(token):
            continue
        if token in NON_BATCH_WORDS:
            continue
        ys.append(word.yc)
    return _median(ys) if ys else _median([w.yc for w in row])


def extract_prices(
    row: list[Word],
    cols: dict[str, float],
    span: float,
    line_height: float | None = None,
    debug_out: dict | None = None,
    batch: str = "",
) -> tuple[float, float, str]:
    """Assign prices only from tight header bands on the name baseline.

    No nearest-number tolerance and no positional min/max fallback: a wrong
    column is worse than a flagged missing price.
    """
    batch_norm = batch.replace(" ", "").upper()
    numeric: list[tuple[Word, float, str]] = []
    for word in row:
        raw = _clean_token(word.text)
        if "%" in raw or "*" in raw or "/" in raw:
            continue
        # Batch already won this row; never promote it into a price column.
        if batch_norm and raw.replace(" ", "").upper() == batch_norm:
            continue
        cleaned = re.sub(r"[^0-9.,]", "", raw).replace(",", ".")
        if not cleaned or cleaned.count(".") > 1:
            continue
        digits = cleaned.replace(".", "")
        if PHONE_RE.search(digits):
            continue
        # A bare 6-8 digit integer is an HSN; a decimal such as 175.0000 is a
        # pharma rate (four-decimal rate columns are common) and must survive.
        if "." not in cleaned and "," not in cleaned and HSN_RE.fullmatch(digits):
            continue
        try:
            value = float(cleaned)
        except ValueError:
            continue
        if value <= 0 or value > 100000:
            continue
        numeric.append((word, value, raw))

    assignments: list[dict] = [
        {
            "text": raw,
            "value": value,
            "x": round(word.xc, 1),
            "y": round(word.yc, 1),
            "accepted_as": None,
            "reasons": [],
        }
        for word, value, raw in numeric
    ]
    baseline = _name_baseline(row, cols)
    height = line_height or _median([w.height for w in row])
    y_tolerance = max(5.0, height * 0.45)

    # Scanned invoices are often slightly rotated. Fit the row's own slope so a
    # price at the right edge is compared against that row's expected y instead
    # of the flat name baseline.
    pts = [(w.xc, w.yc) for w in row]
    n = len(pts)
    mean_x = sum(p[0] for p in pts) / n if n else 0.0
    mean_y = sum(p[1] for p in pts) / n if n else 0.0
    denom = sum((p[0] - mean_x) ** 2 for p in pts)
    row_slope = (
        sum((p[0] - mean_x) * (p[1] - mean_y) for p in pts) / denom
        if denom > 1e-6
        else 0.0
    )

    free_band: tuple[float, float] | None = None
    if "free" in cols:
        free_lo, free_hi = _band_bounds(cols, "free", tight=True)
        if free_lo != float("-inf"):
            free_band = (free_lo, free_hi)

    if debug_out is not None:
        debug_out["numbers"] = assignments
        debug_out["columns"] = {key: round(value, 1) for key, value in cols.items()}
        debug_out["column_bands"] = {
            key: [round(lo, 1), round(hi, 1)]
            for key in cols
            for lo, hi in [_band_bounds(cols, key, tight=True)]
            if lo != float("-inf")
        }
        debug_out["baseline_y"] = round(baseline, 1)
        debug_out["y_tolerance"] = round(y_tolerance, 1)
        debug_out["row_slope"] = round(row_slope, 4)
        candidates: dict[str, list[dict]] = {}
        for key in ("batch", "free"):
            if key not in cols:
                continue
            lo, hi = _band_bounds(cols, key, tight=True)
            candidates[f"{key}_band"] = [
                {"text": word.text, "x": round(word.xc, 1), "y": round(word.yc, 1)}
                for word in row
                if lo <= word.xc <= hi
            ]
        for key in ("rate", "mrp", "amount"):
            if key not in cols:
                continue
            lo, hi = _band_bounds(cols, key, tight=True)
            candidates[f"{key}_band"] = [
                {"text": word.text, "x": round(word.xc, 1), "y": round(word.yc, 1)}
                for word, _value, _raw in numeric
                if lo <= word.xc <= hi
            ]
        debug_out["candidates"] = candidates

    if not numeric:
        return 0.0, 0.0, "no_price"

    if "rate" not in cols and "mrp" not in cols:
        return 0.0, 0.0, "price_columns_missing"

    def accept(key: str) -> tuple[Word, float] | None:
        if key not in cols:
            for entry in assignments:
                entry["reasons"].append(f"{key}:no_header")
            return None
        lo, hi = _band_bounds(cols, key, tight=True)
        candidates: list[tuple[float, int, int, Word, float]] = []
        for index, (word, value, raw) in enumerate(numeric):
            if not (lo <= word.xc <= hi):
                assignments[index]["reasons"].append(f"{key}:outside_band")
                continue
            if (
                key in ("rate", "mrp")
                and free_band is not None
                and free_band[0] <= word.xc <= free_band[1]
            ):
                assignments[index]["reasons"].append(f"{key}:free_band")
                continue
            if key == "rate":
                if value <= 1.0:
                    assignments[index]["reasons"].append("rate:too_low")
                    continue
                is_bare_integer = "." not in raw and "," not in raw
                if is_bare_integer and value in GST_LIKE_VALUES:
                    assignments[index]["reasons"].append("rate:gst_like")
                    continue
            dy = abs(word.yc - baseline)
            expected_y = mean_y + row_slope * (word.xc - mean_x)
            dy_skew = abs(word.yc - expected_y)
            if min(dy, dy_skew) > y_tolerance:
                assignments[index]["reasons"].append(f"{key}:off_baseline")
                continue
            # Prefer a decimal-looking price over a bare integer when both are
            # equally close to the name baseline.
            decimal_rank = 0 if ("." in raw or "," in raw) else 1
            candidates.append((dy, decimal_rank, index, word, value))
        if not candidates:
            return None
        candidates.sort(key=lambda item: (item[0], item[1], item[3].xc))
        _dy, _rank, index, word, value = candidates[0]
        assignments[index]["accepted_as"] = key
        return word, value

    rate = accept("rate")
    mrp = accept("mrp")
    issue = ""

    if rate is not None and mrp is not None and rate[0] is mrp[0]:
        for entry in assignments:
            if entry["accepted_as"] in ("rate", "mrp"):
                entry["accepted_as"] = "ambiguous"
        rate = mrp = None
        issue = "price_columns_ambiguous"

    if rate is not None and mrp is not None:
        cost, mrp_value = rate[1], mrp[1]
        if cost > mrp_value:
            cost, mrp_value = mrp_value, cost
            issue = "cost_mrp_swapped"
    elif rate is not None:
        cost, mrp_value = rate[1], 0.0
        issue = "mrp_missing"
    elif mrp is not None:
        cost, mrp_value = 0.0, mrp[1]
        issue = "cost_missing"
    else:
        cost = mrp_value = 0.0
        issue = "price_unassigned"

    return round(cost, 2), round(mrp_value, 2), issue


def _name_is_medicine_like(name: str, pack: str) -> bool:
    if pack:
        return True
    tokens = set(re.findall(r"[A-Z]+", name.upper()))
    return bool(tokens & DOSAGE_WORDS)


def derive_unit(name: str, pack: str) -> str:
    if pack:
        return pack
    upper = name.upper()
    if any(k in upper for k in ("SYRUP", "SUSP", "LIQUID", "SOLUTION", "SYP")):
        return "Bottle (100 ml)"
    if any(k in upper for k in ("CREAM", "GEL", "OINT", "LOTION")):
        return "Tube (1)"
    if any(k in upper for k in ("INJ", "VIAL", "AMP")):
        return "Vial"
    if any(k in upper for k in ("SACHET", "POUCH")):
        return "Sachet (1)"
    if any(k in upper for k in ("TAB", "CAP", "PILL")):
        return "Strip (10 pills)"
    return "Piece"


# --------------------------------------------------------------------------- #
# Public entry point
# --------------------------------------------------------------------------- #
def parse(words: list[Word], debug: dict | None = None) -> list[ItemSpec]:
    rows = group_rows(words, debug)
    header_index, cols = find_header(rows)
    data_rows = rows[header_index + 1 :] if header_index >= 0 else rows
    line_height = _median([w.height for w in words]) or 1.0

    if debug is not None:
        debug["words"] = [
            {
                "text": w.text,
                "x": round(w.xc, 1),
                "y": round(w.yc, 1),
                "h": round(w.height, 1),
            }
            for w in words
        ]
        debug["rows"] = [
            {
                "index": index,
                "y": round(_median([w.yc for w in row]), 1),
                "words": [w.text for w in row],
            }
            for index, row in enumerate(rows)
        ]
        debug["header_index"] = header_index
        debug["columns"] = {key: round(value, 1) for key, value in cols.items()}
        debug["column_bands"] = {
            key: [round(lo, 1), round(hi, 1)]
            for key in cols
            for lo, hi in [_band_bounds(cols, key, tight=True)]
            if lo != float("-inf")
        }
        debug["dropped"] = []
        debug["items"] = []
        debug["prices"] = []

    def drop(index: int, row: list[Word], reason: str) -> None:
        if debug is not None:
            debug["dropped"].append(
                {"row": index, "reason": reason, "words": [w.text for w in row]}
            )

    # Some invoices print the first medicine's name on the same OCR line as the
    # header labels. Keep that residual as a one-shot name donor for the first
    # data row that has batch/expiry/price but no readable name.
    header_name = ""
    header_company = ""
    header_name_used = False
    if header_index >= 0:
        header_residual = [
            word
            for word in rows[header_index]
            if not (_header_field(word.text)[0] and _header_field(word.text)[1] >= 85)
        ]
        if header_residual:
            header_name = extract_name(header_residual, cols)
            if header_name:
                h_span = (
                    max(w.xc for w in header_residual) - min(w.xc for w in header_residual)
                    if len(header_residual) > 1
                    else 1.0
                )
                header_company = extract_company(
                    header_residual, cols, header_name, h_span
                )
    if debug is not None:
        debug["header_residual_name"] = header_name
        debug["header_residual_company"] = header_company

    items: list[ItemSpec] = []
    for index, row in enumerate(data_rows):
        if len(row) < 2:
            drop(index, row, "too_few_words")
            continue
        if _is_header_row(row):
            drop(index, row, "header_row")
            continue
        text = " ".join(w.text for w in row)
        if FOOTER_RE.search(text):
            drop(index, row, "footer_text")
            continue
        if PHONE_RE.search(text):
            drop(index, row, "phone_number")
            continue
        if BOILER_RE.search(text) and len(row) <= 3:
            drop(index, row, "boilerplate")
            continue

        xs = [w.xc for w in row]
        span = max(xs) - min(xs) if len(xs) > 1 else 1.0

        expiry = extract_expiry(row, cols, span)
        batch = extract_batch(row, cols, span)
        pack = extract_pack(row)
        name = extract_name(row, cols)
        name_from_header = False
        if (
            (not name or len(name) < 3)
            and header_name
            and not header_name_used
            and (batch or expiry)
        ):
            name = header_name
            name_from_header = True
            header_name_used = True
        if not name or len(name) < 3:
            drop(index, row, "name_unreadable")
            continue
        company = extract_company(row, cols, name, span)
        if name_from_header and not company:
            company = header_company
        unit = derive_unit(name, pack)
        price_debug: dict = {}
        cost, mrp, price_issue = extract_prices(
            row, cols, span, line_height=line_height, debug_out=price_debug,
            batch=batch,
        )
        if debug is not None:
            price_debug["row"] = index
            price_debug["name"] = name
            debug["prices"].append(price_debug)

        if cost > 100000 or mrp > 100000:
            drop(index, row, "price_out_of_range")
            continue
        # Keep a readable medicine row even when some fields are missing.
        # Only discard rows that carry no medicine evidence at all.
        unpriced = cost <= 0 and mrp <= 0
        if unpriced and not expiry and not company and not _name_is_medicine_like(name, pack):
            drop(index, row, "unpriced_non_medicine_row")
            continue
        if unpriced and not batch and not expiry and not company:
            drop(index, row, "no_price_batch_expiry_company")
            continue

        item = ItemSpec(
            name=name,
            company=company,
            unit=unit,
            batch=batch,
            expiry=expiry,
            mrp=mrp,
            cost=cost,
        )
        if price_issue:
            item.issues.append(price_issue)
        if name_from_header:
            item.issues.append("name_from_header")
        items.append(item)
        if debug is not None:
            debug["items"].append({"name": name, "batch": batch, "price_issue": price_issue})

    # De-duplicate within one bill with a full row signature. Medicine name +
    # batch + expiry alone is not unique when one bill repeats a batch.
    unique: dict[tuple[str, str, str, float, float, str], ItemSpec] = {}
    for item in items:
        key = (
            item.name.upper(),
            item.batch.upper(),
            item.expiry,
            round(item.cost, 2),
            round(item.mrp, 2),
            item.company.upper(),
        )
        unique.setdefault(key, item)
    return list(unique.values())
