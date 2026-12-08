"""Offline OCR wrapper around RapidOCR (ONNX, no system binaries)."""
from __future__ import annotations

import numpy as np

from .models import Word

_engine = None


def _get_engine():
    global _engine
    if _engine is None:
        from rapidocr_onnxruntime import RapidOCR

        _engine = RapidOCR()
    return _engine


def recognize(image: np.ndarray) -> list[Word]:
    """Return OCR words with bounding boxes in reading order."""
    if image is None:
        return []
    engine = _get_engine()
    result, _elapsed = engine(np.asarray(image))
    words: list[Word] = []
    for entry in result or []:
        try:
            box, text, score = entry[0], entry[1], entry[2]
        except (IndexError, TypeError):
            continue
        text = str(text).strip()
        if not text:
            continue
        xs = [float(p[0]) for p in box]
        ys = [float(p[1]) for p in box]
        words.append(
            Word(
                text=text,
                x0=min(xs),
                y0=min(ys),
                x1=max(xs),
                y1=max(ys),
                conf=float(score),
            )
        )
    words.sort(key=lambda w: (w.yc, w.xc))
    return words
