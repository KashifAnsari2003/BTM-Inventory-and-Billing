"""Per-chat JSON storage: per-bill files, master file, ledger, counters."""
from __future__ import annotations

import json
import os
import shutil
import tempfile
from datetime import datetime, timezone
from pathlib import Path

from .config import DATA_DIR, SCHEMA_NAME


def _now() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")


def _read_json(path: Path, default):
    if not path.exists():
        return default
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return default


def _write_json(path: Path, payload) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=str(path.parent), suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(payload, handle, ensure_ascii=False, indent=2)
            handle.write("\n")
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


class ChatStore:
    def __init__(self, chat_id: int | str):
        self.chat_id = str(chat_id)
        self.root = DATA_DIR / "chats" / self.chat_id
        self.incoming = self.root / "incoming"
        self.output = self.root / "Output_JSON"
        self.incoming.mkdir(parents=True, exist_ok=True)
        self.output.mkdir(parents=True, exist_ok=True)

    # ------------------------------------------------------------------ #
    @property
    def master_path(self) -> Path:
        return self.output / "medicine_master.json"

    @property
    def _counter_path(self) -> Path:
        return self.root / "counter.json"

    @property
    def _ledger_path(self) -> Path:
        return self.root / "ledger.json"

    # ------------------------------------------------------------------ #
    def seen_file(self, digest: str) -> str | None:
        ledger = _read_json(self._ledger_path, {})
        return ledger.get(digest)

    def remember_file(self, digest: str, bill_name: str) -> None:
        ledger = _read_json(self._ledger_path, {})
        ledger[digest] = bill_name
        _write_json(self._ledger_path, ledger)

    # ------------------------------------------------------------------ #
    def _next_index(self) -> int:
        data = _read_json(self._counter_path, {"next": 1})
        index = int(data.get("next", 1))
        data["next"] = index + 1
        _write_json(self._counter_path, data)
        return index

    def save_bill(self, bill: dict) -> Path:
        index = self._next_index()
        name = f"bill_{index:03d}.json"
        bill["bill_file"] = name
        path = self.output / name
        _write_json(path, bill)
        return path

    def save_debug(self, payload: dict, bill_name: str) -> Path:
        """Write row/column assignment diagnostics for one bill.

        The latest copy is also kept at <chat>/debug_rows.json so it can be
        inspected without knowing the bill number.
        """
        stem = Path(bill_name).stem
        path = self.root / "debug" / f"{stem}.debug.json"
        _write_json(path, payload)
        _write_json(self.root / "debug_rows.json", payload)
        return path

    # ------------------------------------------------------------------ #
    def upsert_master(self, items: list[dict], source_bill: str) -> Path:
        master = _read_json(
            self.master_path,
            {"schema": SCHEMA_NAME, "created_at": _now(), "items": []},
        )
        existing: dict[str, dict] = {}
        order: list[str] = []
        for row in master.get("items", []):
            key = self._row_key(row)
            if key not in existing:
                order.append(key)
            existing[key] = row

        for item in items:
            key = self._row_key(item)
            row = dict(item)
            row["source_bill"] = source_bill
            row["updated_at"] = _now()
            if key not in existing:
                order.append(key)
            existing[key] = row

        master["schema"] = SCHEMA_NAME
        master["updated_at"] = _now()
        master["items"] = [existing[key] for key in order if key in existing]
        _write_json(self.master_path, master)
        return self.master_path

    @staticmethod
    def _row_key(row: dict) -> str:
        identity = row.get("catalog_id") or row.get("lookup_key") or row.get("name", "")
        batch = str(row.get("batch", "")).upper()
        expiry = str(row.get("expiry", ""))
        # Never collapse rows that are missing batch/expiry; that merges
        # different medicines into one master record.
        if not batch or not expiry:
            name = str(row.get("name", "")).upper()
            cost = row.get("cost", "")
            mrp = row.get("mrp", "")
            return f"{identity}|{batch}|{expiry}|{name}|{cost}|{mrp}"
        return f"{identity}|{batch}|{expiry}"

    # ------------------------------------------------------------------ #
    def stats(self) -> dict:
        master = _read_json(self.master_path, {"items": []})
        items = master.get("items", [])
        return {
            "total": len(items),
            "catalog": sum(1 for i in items if i.get("match") == "catalog"),
            "custom": sum(1 for i in items if i.get("match") == "custom"),
            "review": sum(1 for i in items if i.get("needs_review")),
        }

    def reset(self) -> None:
        if self.root.exists():
            shutil.rmtree(self.root, ignore_errors=True)
        self.incoming.mkdir(parents=True, exist_ok=True)
        self.output.mkdir(parents=True, exist_ok=True)
