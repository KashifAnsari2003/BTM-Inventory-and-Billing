"""Local CLI so the pipeline can be tested without Telegram."""
from __future__ import annotations

import argparse
import shutil
import sys
from pathlib import Path

from .catalog import Catalog
from .config import DATA_DIR
from .pipeline import process_image
from .storage import ChatStore

IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".tif", ".tiff"}


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser(description="Process invoice images into BTM JSON.")
    parser.add_argument("--image", help="Single image path")
    parser.add_argument("--folder", help="Folder of images")
    parser.add_argument("--out", help="Optional folder to copy JSON output into")
    parser.add_argument("--catalog", help="Override catalog JSON path")
    args = parser.parse_args(argv)

    catalog = Catalog(args.catalog) if args.catalog else Catalog()
    print(f"Catalog loaded: {catalog.size} items")

    paths: list[Path] = []
    if args.image:
        paths.append(Path(args.image))
    if args.folder:
        folder = Path(args.folder)
        paths.extend(
            p for p in sorted(folder.iterdir()) if p.is_file() and p.suffix.lower() in IMAGE_EXT
        )
    if not paths:
        parser.print_help()
        return 2

    store = ChatStore("cli")
    for path in paths:
        if not path.exists():
            print(f"skip (missing): {path}")
            continue
        bill = process_image(path, store, catalog, source_type="folder", source_name=path.name)
        summary = bill["summary"]
        print(
            f"{path.name}: {summary['total']} item(s) "
            f"(catalog={summary['catalog']}, custom={summary['custom']}, "
            f"review={summary['review']}) quality={bill['quality']['accepted']}"
        )
        for item in bill["items"]:
            flag = "  !" if item["needs_review"] else ""
            print(
                f"   - {item['name']} | {item['company']} | {item['batch']} | "
                f"{item['expiry']} | cost={item['cost']} mrp={item['mrp']} | "
                f"{item['match']}{flag}"
            )

    print(f"Master: {store.master_path}")
    if args.out:
        target = Path(args.out)
        target.mkdir(parents=True, exist_ok=True)
        shutil.copy2(store.master_path, target / "medicine_master.json")
        for bill_file in store.output.glob("bill_*.json"):
            shutil.copy2(bill_file, target / bill_file.name)
        print(f"Copied output to: {target}")
    print(f"Data dir: {DATA_DIR}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
