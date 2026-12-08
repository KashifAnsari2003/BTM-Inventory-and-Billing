"""Detect the upright orientation of a bill photo.

Invoices are often photographed sideways or upside down. OCR still returns
readable text for a rotated page, but the table structure collapses. We try
the four right angles on a downscaled copy and pick the one where the page
markers (invoice header near the top, totals near the bottom) look correct.

The real OCR then runs once on the full-resolution winner.
"""
from __future__ import annotations

import cv2
import numpy as np

from .ocr import recognize
from .parser import find_header, group_rows

ANGLES = (0, 90, 180, 270)
SAMPLE_SIDE = 1400
MAX_SKEW_DEG = 15.0
MIN_SKEW_DEG = 0.3

# Tokens that live near the top of an invoice.
TOP_MARKERS = (
    "TAXINVOICE",
    "CUSTOMERCOPY",
    "RETAILINVOICE",
    "GSTIN",
    "PRODUCTDESCRIPTION",
    "PARTICULARS",
    "INVOICENO",
    "INV.NO",
    "BILLNO",
)
# Tokens that live near the bottom of an invoice.
BOTTOM_MARKERS = (
    "TOTQTY",
    "TOTITEM",
    "GRAND",
    "FORORDER",
    "SUBJECTTO",
    "GOODSONCE",
    "AUTHORISED",
    "SIGNATURE",
    "INWORDS",
    "ROUNDOFF",
)


def _rotate(image: np.ndarray, angle: int) -> np.ndarray:
    if angle == 90:
        return cv2.rotate(image, cv2.ROTATE_90_CLOCKWISE)
    if angle == 180:
        return cv2.rotate(image, cv2.ROTATE_180)
    if angle == 270:
        return cv2.rotate(image, cv2.ROTATE_90_COUNTERCLOCKWISE)
    return image


def _small(image: np.ndarray, side: int = SAMPLE_SIDE) -> np.ndarray:
    height, width = image.shape[:2]
    longest = max(height, width)
    if longest <= side:
        return image
    scale = side / float(longest)
    return cv2.resize(image, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)


def _marker_score(words, height: float) -> tuple[float, int]:
    """Positive when the invoice header is up and totals are down."""
    if not words or height <= 0:
        return 0.0, 0
    top: list[float] = []
    bottom: list[float] = []
    for word in words:
        token = word.text.upper().replace(" ", "")
        y = word.yc / height
        if any(marker in token for marker in TOP_MARKERS):
            top.append(y)
        if any(marker in token for marker in BOTTOM_MARKERS):
            bottom.append(y)
    score = 0.0
    if top:
        score += 0.5 - (sum(top) / len(top))
    if bottom:
        score += (sum(bottom) / len(bottom)) - 0.5
    return score, len(top) + len(bottom)


def _table_score(words) -> tuple[float, int]:
    """Fallback when a bill has no markers: count header columns."""
    if not words:
        return 0.0, 0
    rows = group_rows(words)
    header_index, cols = find_header(rows)
    bonus = 0.0
    if header_index >= 0 and rows:
        bonus = max(0.0, 1.0 - header_index / len(rows)) * 0.05
    return len(cols) * 0.2 + bonus, len(cols)


def _score(words, height: float) -> tuple[float, int]:
    marker, hits = _marker_score(words, height)
    if hits >= 2:
        return marker, hits
    table, cols = _table_score(words)
    # Blend so a single weak marker does not beat a real table header.
    return marker + table, max(hits, cols)


def choose_rotation(image: np.ndarray) -> tuple[int, np.ndarray]:
    """Return (clockwise angle applied, upright_image)."""
    if image is None:
        return 0, image

    sample = _small(image)
    height, width = sample.shape[:2]

    first_words = recognize(sample)
    first_score, _ = _score(first_words, height)
    if first_score >= 0.5:
        return 0, image

    best_angle, best_score = 0, first_score
    for angle in ANGLES[1:]:
        rotated = _rotate(sample, angle)
        words = recognize(rotated)
        score, _hits = _score(words, rotated.shape[0])
        if score > best_score:
            best_angle, best_score = angle, score

    return best_angle, _rotate(image, best_angle)


def estimate_skew(image: np.ndarray) -> float:
    """Estimate page tilt in degrees from near-horizontal table lines."""
    if image is None:
        return 0.0
    sample = _small(image, 1600)
    gray = cv2.cvtColor(sample, cv2.COLOR_BGR2GRAY)
    edges = cv2.Canny(gray, 50, 150, apertureSize=3)
    height, width = gray.shape[:2]
    lines = cv2.HoughLinesP(
        edges,
        1,
        np.pi / 180.0,
        threshold=100,
        minLineLength=int(width * 0.25),
        maxLineGap=20,
    )
    if lines is None or len(lines) < 5:
        return 0.0
    angles: list[float] = []
    for line in lines[:, 0]:
        x1, y1, x2, y2 = (float(v) for v in line[:4])
        dx, dy = x2 - x1, y2 - y1
        if abs(dx) < 1.0:
            continue
        angle = float(np.degrees(np.arctan2(dy, dx)))
        if abs(angle) <= MAX_SKEW_DEG:
            angles.append(angle)
    if len(angles) < 5:
        return 0.0
    skew = float(np.median(angles))
    return skew if abs(skew) >= MIN_SKEW_DEG else 0.0


def deskew(image: np.ndarray) -> np.ndarray:
    """Straighten a slightly tilted bill photo."""
    skew = estimate_skew(image)
    if abs(skew) < MIN_SKEW_DEG:
        return image
    height, width = image.shape[:2]
    center = (width / 2.0, height / 2.0)
    matrix = cv2.getRotationMatrix2D(center, skew, 1.0)
    return cv2.warpAffine(
        image,
        matrix,
        (width, height),
        flags=cv2.INTER_CUBIC,
        borderMode=cv2.BORDER_REPLICATE,
    )
