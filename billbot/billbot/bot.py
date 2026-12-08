"""Telegram front-end for the bill pipeline."""
from __future__ import annotations

import asyncio
import logging
from pathlib import Path

from telegram import Update
from telegram.ext import (
    Application,
    CommandHandler,
    ContextTypes,
    MessageHandler,
    filters,
)

from .catalog import Catalog
from .config import BOT_TOKEN, DATA_DIR, MAX_TELEGRAM_MB
from .pipeline import file_digest, process_image
from .storage import ChatStore

log = logging.getLogger("billbot")

VALID_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".tif", ".tiff"}

HELP_TEXT = (
    "*BTM Bill Bot*\n\n"
    "Invoice ki photo bhejo (file ya image). Main offline OCR karke JSON bana dunga.\n\n"
    "Output me har medicine ka:\n"
    "`name, company, batch, expiry, MRP, cost`\n"
    "`quantity = null`, `stocked = false` (stock set nahi hota)\n\n"
    "*Commands*\n"
    "/stats — kitne items ban chuke\n"
    "/export — `medicine_master.json` bhejo\n"
    "/debug — last bill ka OCR/row/price debug JSON bhejo\n"
    "/reset — is chat ka data saaf karo\n"
    "/help — ye message\n\n"
    "Aap ek ke baad ek multiple bill bhej sakte ho — koi limit nahi."
)


async def start(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    await update.message.reply_text(HELP_TEXT, parse_mode="Markdown")


async def help_cmd(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    await update.message.reply_text(HELP_TEXT, parse_mode="Markdown")


async def stats(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    store = ChatStore(update.effective_chat.id)
    data = store.stats()
    await update.message.reply_text(
        f"Items: {data['total']}\n"
        f"Catalog match: {data['catalog']}\n"
        f"Custom: {data['custom']}\n"
        f"Needs review: {data['review']}"
    )


async def export(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    store = ChatStore(update.effective_chat.id)
    if not store.master_path.exists():
        await update.message.reply_text("Abhi koi item nahi hai. Pehle bill bhejo.")
        return
    await update.message.reply_document(
        document=store.master_path.read_bytes(),
        filename="medicine_master.json",
        caption=f"Medicine master ({store.stats()['total']} items)",
    )


async def debug_cmd(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    store = ChatStore(update.effective_chat.id)
    path = store.root / "debug_rows.json"
    if not path.exists():
        await update.message.reply_text("Abhi koi debug data nahi hai. Pehle bill bhejo.")
        return
    await update.message.reply_document(
        document=path.read_bytes(),
        filename=f"debug_{store.chat_id}.json",
        caption="Last bill: OCR words, row groups, column bands, price assignments, drop reasons.",
    )


async def reset(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    store = ChatStore(update.effective_chat.id)
    store.reset()
    await update.message.reply_text("Is chat ka data saaf ho gaya.")


def _pick_file(update: Update) -> tuple[str, str] | None:
    """Return (file_id, suggested_name) for a photo or image document."""
    message = update.message
    if message.photo:
        return message.photo[-1].file_id, f"photo_{message.message_id}.jpg"
    document = message.document
    if document and (document.file_name or "").lower().endswith(tuple(VALID_EXT)):
        name = document.file_name or f"file_{message.message_id}.jpg"
        return document.file_id, Path(name).name
    return None


async def handle_image(update: Update, context: ContextTypes.DEFAULT_TYPE) -> None:
    picked = _pick_file(update)
    if picked is None:
        await update.message.reply_text("Ye image nahi lagti. JPG/PNG bill bhejo.")
        return

    file_id, filename = picked
    store = ChatStore(update.effective_chat.id)

    status = await update.message.reply_text("Bill aa gaya. OCR chal raha hai…")

    try:
        tg_file = await context.bot.get_file(file_id)
        if tg_file.file_size and tg_file.file_size > MAX_TELEGRAM_MB * 1024 * 1024:
            await status.edit_text(
                f"File {MAX_TELEGRAM_MB}MB se badi hai. Telegram limit hai — "
                "thoda crop/compress karke bhejo."
            )
            return

        target = store.incoming / f"{update.message.message_id}_{filename}"
        await tg_file.download_to_drive(custom_path=str(target))

        digest = file_digest(target)
        seen = store.seen_file(digest)
        if seen:
            await status.edit_text(f"Ye bill pehle process ho chuka hai ({seen}). Skip.")
            return

        catalog: Catalog = context.application.bot_data["catalog"]
        bill = await asyncio.to_thread(
            process_image, target, store, catalog, "telegram", filename
        )
        store.remember_file(digest, Path(bill["bill_path"]).name)

        summary = bill["summary"]
        quality = bill["quality"]

        if not quality["accepted"]:
            note = {
                "low_resolution": "Photo chhoti hai — dobara full-res me bhejo.",
                "blurry": "Photo blurry hai — dobara steady photo bhejo.",
                "unreadable": "File padhi nahi ja saki.",
            }.get(quality.get("reason", ""), "Quality low hai, result review karo.")

        lines = [
            f"*{summary['total']} item(s) mile*",
            f"Catalog: {summary['catalog']} | Custom: {summary['custom']} | Review: {summary['review']}",
        ]
        if not quality["accepted"]:
            lines.append(f"⚠️ {note}")

        preview = bill["items"][:5]
        for item in preview:
            flag = " ⚠️" if item["needs_review"] else ""
            lines.append(
                f"• `{item['name']}` — {item['company']}\n"
                f"  B:{item['batch']} E:{item['expiry']} "
                f"C:{item['cost']} M:{item['mrp']}{flag}"
            )
        if len(bill["items"]) > len(preview):
            lines.append(f"… +{len(bill['items']) - len(preview)} more")

        await status.edit_text("\n".join(lines), parse_mode="Markdown")

        await update.message.reply_document(
            document=Path(bill["bill_path"]).read_bytes(),
            filename=Path(bill["bill_path"]).name,
            caption="Per-bill JSON",
        )
        await update.message.reply_document(
            document=store.master_path.read_bytes(),
            filename="medicine_master.json",
            caption=f"Master ({store.stats()['total']} items)",
        )

    except Exception as exc:  # noqa: BLE001
        log.exception("Failed to process bill")
        await status.edit_text(f"Error: {exc}")


async def on_error(update: object, context: ContextTypes.DEFAULT_TYPE) -> None:
    log.error("Unhandled error", exc_info=context.error)


def build_app() -> Application:
    if not BOT_TOKEN:
        raise SystemExit(
            "TELEGRAM_BOT_TOKEN missing. billbot/.env me token daalo "
            "(BotFather se lo)."
        )

    async def post_init(application: Application) -> None:
        DATA_DIR.mkdir(parents=True, exist_ok=True)
        catalog = await asyncio.to_thread(Catalog)
        application.bot_data["catalog"] = catalog
        log.info("Catalog loaded: %s items", catalog.size)

    app = (
        Application.builder()
        .token(BOT_TOKEN)
        .post_init(post_init)
        .build()
    )

    app.add_handler(CommandHandler("start", start))
    app.add_handler(CommandHandler("help", help_cmd))
    app.add_handler(CommandHandler("stats", stats))
    app.add_handler(CommandHandler("export", export))
    app.add_handler(CommandHandler("json", export))
    app.add_handler(CommandHandler("debug", debug_cmd))
    app.add_handler(CommandHandler("reset", reset))
    app.add_handler(
        MessageHandler(filters.PHOTO | filters.Document.IMAGE, handle_image)
    )
    app.add_error_handler(on_error)
    return app


def main() -> None:
    logging.basicConfig(
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
        level=logging.INFO,
    )
    app = build_app()
    log.info("Bill bot polling…")
    app.run_polling(allowed_updates=Update.ALL_TYPES)
