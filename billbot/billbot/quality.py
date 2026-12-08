"""Image loading and quality gate (rotation + sharpness)."""
from __future__ import annotations

from pathlib import Path

import cv2
import numpy as np

from .config import BLUR_MIN, MIN_SIDE


def load_image(path: str | Path) -> np.ndarray | None:
    """Read an image even when the path contains non-ASCII characters."""
    try:
        data = np.fromfile(str(path), dtype=np.uint8)
    except OSError:
        return None
    if data.size == 0:
        return None
    return cv2.imdecode(data, cv2.IMREAD_COLOR)


def sharpness(gray: np.ndarray) -> float:
    return float(cv2.Laplacian(gray, cv2.CV_64F).var())


def assess(image: np.ndarray) -> dict:
    if image is None:
        return {
            "width": 0,
            "height": 0,
            "min_side": 0,
            "blur_score": 0.0,
            "accepted": False,
            "reason": "unreadable",
        }
    height, width = image.shape[:2]
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    # Downscale only for the blur estimate so huge photos stay fast.
    scale = 1.0
    if max(width, height) > 2000:
        scale = 2000.0 / max(width, height)
    sample = cv2.resize(gray, None, fx=scale, fy=scale) if scale < 1.0 else gray
    blur = sharpness(sample)
    min_side = min(width, height)
    accepted = min_side >= MIN_SIDE and blur >= BLUR_MIN
    reason = ""
    if min_side < MIN_SIDE:
        reason = "low_resolution"
    elif blur < BLUR_MIN:
        reason = "blurry"
    return {
        "width": width,
        "height": height,
        "min_side": min_side,
        "blur_score": round(blur, 1),
        "accepted": accepted,
        "reason": reason,
    }
