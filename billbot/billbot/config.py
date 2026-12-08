"""Central configuration for the bill bot."""
from __future__ import annotations

import os
from pathlib import Path

from dotenv import load_dotenv

BASE_DIR = Path(__file__).resolve().parent.parent  # .../billbot
load_dotenv(BASE_DIR / ".env")


def _env_path(key: str, default: Path) -> Path:
    raw = os.getenv(key, "").strip()
    return Path(raw).expanduser() if raw else default


DATA_DIR = _env_path("BILLBOT_DATA", BASE_DIR / "data")
CATALOG_PATH = _env_path(
    "BILLBOT_CATALOG",
    BASE_DIR.parent / "app" / "src" / "main" / "assets" / "medicine_catalog.json",
)
BOT_TOKEN = os.getenv("TELEGRAM_BOT_TOKEN", "").strip()

# Image quality gate
MIN_SIDE = int(os.getenv("BILLBOT_MIN_SIDE", "1200"))
BLUR_MIN = float(os.getenv("BILLBOT_BLUR_MIN", "80"))

# Catalog matching
FUZZY_NAME_MIN = float(os.getenv("BILLBOT_FUZZY_NAME_MIN", "90"))
FUZZY_COMPANY_MIN = float(os.getenv("BILLBOT_FUZZY_COMPANY_MIN", "88"))

# Bot behaviour
MAX_TELEGRAM_MB = 20  # Bot API download limit
SCHEMA_NAME = "btm.medicine_master.v2"
