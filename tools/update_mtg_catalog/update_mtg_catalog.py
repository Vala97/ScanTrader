#!/usr/bin/env python3
"""Append new paper English Magic cards to the published Milo .npz.

Downloads the catalog named by stcat-index.json, finds Scryfall ids that are
missing, embeds only those images with model.onnx, and writes a full new .npz.
Images are not kept. This script never uploads a GitHub release.
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import io
import json
import subprocess
import sys
import time
import zipfile
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "publish_stcat"))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import gallery_metadata  # noqa: E402
from publish_stcat import index_matches_catalog  # noqa: E402

import numpy as np
import requests
from PIL import Image

INDEX_URL = "https://github.com/Vala97/ScanTrader/releases/download/stcat/stcat-index.json"
MODEL_URL = "https://huggingface.co/HanClinto/milo/resolve/main/model.onnx"
MODEL_SHA256 = "bd13d8d60383c69da04dce261f32e93fdaeaa8fd618fbc991e7385f71b3d45df"
SCRYFALL = "https://api.scryfall.com"
USER_AGENT = "ScanTrader-update-mtg-catalog/1.0 (https://github.com/Vala97/ScanTrader)"
INPUT_SIZE = 448
EMBED_DIM = 128
MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32).reshape(3, 1, 1)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32).reshape(3, 1, 1)
MIN_REQUEST_GAP = 0.1  # at most 10 requests per second


def log(msg: str) -> None:
    print(msg, flush=True)


def version_parts(value: str) -> list[int]:
    parts: list[int] = []
    for piece in value.strip().split("."):
        if piece.isdigit():
            parts.append(int(piece))
        elif piece == "":
            parts.append(0)
        else:
            raise ValueError(f"versione non numerica: {value}")
    return parts or [0]


def version_greater(left: str, right: str) -> bool:
    a = version_parts(left)
    b = version_parts(right)
    n = max(len(a), len(b))
    a += [0] * (n - len(a))
    b += [0] * (n - len(b))
    return a > b


def dotted_date(iso_day: str) -> str:
    year, month, day = iso_day.split("-")
    return f"{int(year)}.{int(month)}.{int(day)}"


def utc_today() -> str:
    return datetime.now(timezone.utc).date().isoformat()


def choose_version(current: str, newest_set_day: str | None, today: str) -> str:
    """Newest released set date, otherwise today. Never a future day.

    Always strictly newer than the published version. The app decides a
    catalog is an update only when the dotted version compares greater
    (PokemonCatalogIndex.isUpdate); sha256 is an integrity check after
    the download, not the update gate. A version inflated by a preview
    set must therefore keep climbing, not jump back to a real set date.
    """
    candidates = []
    if newest_set_day and newest_set_day <= today:
        candidates.append(dotted_date(newest_set_day))
    candidates.append(dotted_date(today))
    for candidate in candidates:
        if version_greater(candidate, current):
            return candidate
    parts = version_parts(current)
    parts[-1] += 1
    return ".".join(str(part) for part in parts)


def paper_english(card: dict) -> bool:
    """English paper printing. Digital-only (Arena/MTGO without paper) is out.

    Milo's English catalog rows are lang=en and one id per Scryfall printing.
    A back face is not a second id.
    """
    if (card.get("lang") or "").lower() != "en":
        return False
    games = card.get("games") or []
    if "paper" not in games:
        return False
    return front_image_url(card) is not None


def front_image_url(card: dict) -> str | None:
    uris = card.get("image_uris") or {}
    for key in ("large", "normal", "png"):
        url = uris.get(key)
        if isinstance(url, str) and url.startswith("https://"):
            return url
    faces = card.get("card_faces") or []
    if faces:
        face_uris = faces[0].get("image_uris") or {}
        for key in ("large", "normal", "png"):
            url = face_uris.get(key)
            if isinstance(url, str) and url.startswith("https://"):
                return url
    return None


class Pace:
    def __init__(self, gap: float = MIN_REQUEST_GAP) -> None:
        self.gap = gap
        self._next = 0.0

    def wait(self) -> None:
        now = time.monotonic()
        if now < self._next:
            time.sleep(self._next - now)
        self._next = time.monotonic() + self.gap


def request_json(session: requests.Session, url: str, pace: Pace) -> dict:
    pace.wait()
    response = session.get(url, timeout=120, headers={"Accept": "application/json"})
    if response.status_code == 404:
        return {"data": [], "has_more": False}
    response.raise_for_status()
    return response.json()


def mtg_entry(index: dict) -> dict:
    catalogs = index.get("catalogs")
    if not isinstance(catalogs, list):
        raise SystemExit("stcat-index.json senza catalogs")
    chosen = None
    for entry in catalogs:
        if not isinstance(entry, dict):
            continue
        catalog_id = str(entry.get("id") or "").lower()
        if catalog_id in {"mtg", "magic"} or catalog_id.startswith(("mtg-", "magic-")):
            if chosen is None or version_greater(str(entry.get("version") or "0"), str(chosen.get("version") or "0")):
                chosen = entry
    if chosen is None or not str(chosen.get("url") or "").startswith("https://"):
        raise SystemExit("indice senza una riga mtg")
    return chosen


def load_catalog(path: Path) -> tuple[np.ndarray, list[str], int]:
    with np.load(path, allow_pickle=False) as data:
        if "embeddings" not in data.files or "card_ids" not in data.files:
            raise SystemExit(f"{path.name} non ha embeddings e card_ids")
        embeddings = np.array(data["embeddings"], dtype=np.float32, copy=True)
        raw_ids = data["card_ids"]
        ids = [str(item).replace("\x00", "").strip() for item in raw_ids.tolist()]
        width = raw_ids.dtype.itemsize // 4 if raw_ids.dtype.kind == "U" else 36
    if embeddings.ndim != 2 or embeddings.shape[1] != EMBED_DIM:
        raise SystemExit(f"embeddings shape {embeddings.shape}, atteso (*, {EMBED_DIM})")
    if embeddings.shape[0] != len(ids):
        raise SystemExit("embeddings e card_ids hanno lunghezze diverse")
    return embeddings, ids, max(width, 36)


def save_catalog(
    path: Path,
    embeddings: np.ndarray,
    ids: list[str],
    width: int,
    metadata: list[dict | None] | None = None,
) -> None:
    """NumPy 1.0 .npy inside the zip. The app rejects npy 2.0.

    With metadata, five unicode arrays are added (meta_names, meta_sets,
    meta_set_names, meta_numbers, meta_images). Apps that only read
    embeddings and card_ids ignore them.
    """
    needed = max(width, max((len(item) for item in ids), default=1))
    id_array = np.array(ids, dtype=f"<U{needed}")
    matrix = np.ascontiguousarray(embeddings, dtype="<f4")
    emb_buf = io.BytesIO()
    id_buf = io.BytesIO()
    np.lib.format.write_array(emb_buf, matrix, version=(1, 0))
    np.lib.format.write_array(id_buf, id_array, version=(1, 0))
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_STORED) as archive:
        archive.writestr("embeddings.npy", emb_buf.getvalue())
        archive.writestr("card_ids.npy", id_buf.getvalue())
        if metadata is not None:
            if len(metadata) != len(ids):
                raise SystemExit("metadata e id hanno lunghezze diverse")
            for array_name, field in zip(gallery_metadata.NPZ_ARRAYS, gallery_metadata.FIELDS):
                values = [str((row or {}).get(field) or "") for row in metadata]
                longest = max((len(v) for v in values), default=1)
                buf = io.BytesIO()
                np.lib.format.write_array(
                    buf,
                    np.array(values, dtype=f"<U{max(longest, 1)}"),
                    version=(1, 0),
                )
                archive.writestr(f"{array_name}.npy", buf.getvalue())


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_file(session: requests.Session, url: str, dest: Path, pace: Pace, expected_sha: str | None = None) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and dest.stat().st_size > 0:
        if expected_sha is None or sha256_file(dest) == expected_sha:
            return
        dest.unlink()
    pace.wait()
    tmp = dest.with_suffix(dest.suffix + ".part")
    with session.get(url, stream=True, timeout=300) as response:
        response.raise_for_status()
        with tmp.open("wb") as handle:
            for chunk in response.iter_content(1024 * 1024):
                if chunk:
                    handle.write(chunk)
    if expected_sha is not None and sha256_file(tmp) != expected_sha:
        tmp.unlink(missing_ok=True)
        raise SystemExit(f"sha256 inatteso per {dest.name}")
    tmp.replace(dest)


def preprocess(img: Image.Image) -> np.ndarray:
    rgb = img.convert("RGB").resize((INPUT_SIZE, INPUT_SIZE), Image.Resampling.BILINEAR)
    arr = np.asarray(rgb, dtype=np.float32) / 255.0
    chw = np.transpose(arr, (2, 0, 1))
    return ((chw - MEAN) / STD)[np.newaxis, ...]


def l2_normalize(vector: np.ndarray) -> np.ndarray:
    norm = float(np.linalg.norm(vector))
    if norm <= 0:
        return vector.astype(np.float32)
    return (vector / norm).astype(np.float32)


def version_to_iso(version: str) -> str:
    """`2026.07.09` or `2026.07.09.1` → `2026-07-09`. Empty when it is not a date."""
    parts = version.strip().split(".")
    if len(parts) < 3:
        return ""
    year, month, day = parts[0], parts[1], parts[2]
    if not (year.isdigit() and month.isdigit() and day.isdigit()):
        return ""
    return f"{int(year):04d}-{int(month):02d}-{int(day):02d}"


def released_paper_sets(sets: list[dict], today: str) -> list[dict]:
    """Paper sets already released on `today` (UTC, YYYY-MM-DD). Previews stay out."""
    found: list[dict] = []
    for item in sets:
        if not isinstance(item, dict) or item.get("digital") is True:
            continue
        code = str(item.get("code") or "").strip().lower()
        released = str(item.get("released_at") or "")
        if code and released and released <= today:
            found.append(item)
    return found


def sets_to_refresh(released_counts: dict[str, int], known_counts: dict[str, int]) -> list[str]:
    """Released set codes missing from the catalog, or whose card count changed.

    `released_counts` must already exclude previews. Comparison is by code and
    count, not by the newest release date, so a future set cannot hide an
    older one or new cards inside a set that is already published.
    """
    return sorted(
        code for code, count in released_counts.items()
        if known_counts.get(code, 0) != count
    )


def partition_catalog_cards(
    cards,
    known: set[str],
    released_codes: set[str],
) -> tuple[list[dict], set[str], set[str], dict[str, int], dict[str, int]]:
    """Cards to embed, unreleased ids to drop, kept set codes, and card counts.

    English paper cards only. A set code outside `released_codes` is a preview
    or a digital set: its rows are removed and no new row is added.
    The two count maps are released-set code to english paper printings in the
    bulk, and how many of those are already in the catalog.
    """
    to_add: list[dict] = []
    drop_ids: set[str] = set()
    present: set[str] = set()
    seen: set[str] = set()
    released_counts: dict[str, int] = {}
    known_counts: dict[str, int] = {}
    for card in cards:
        if not isinstance(card, dict) or not paper_english(card):
            continue
        code = str(card.get("set") or "").strip().lower()
        card_id = str(card.get("id") or "")
        if not card_id or not code:
            continue
        if code not in released_codes:
            if card_id in known:
                drop_ids.add(card_id)
            continue
        if card_id in seen:
            continue
        seen.add(card_id)
        released_counts[code] = released_counts.get(code, 0) + 1
        if card_id in known:
            known_counts[code] = known_counts.get(code, 0) + 1
            present.add(code)
            continue
        to_add.append(card)
        present.add(code)
    return to_add, drop_ids, present, released_counts, known_counts


# Higher prefers a main product when several sets share a release day.
# Unknown Scryfall set_type values sit in the middle, above tokens/promos.
SET_TYPE_PRIORITY = {
    "expansion": 100,
    "core": 100,
    "masters": 90,
    "draft_innovation": 90,
    "commander": 80,
    "funny": 80,
    "masterpiece": 70,
    "from_the_vault": 70,
    "spellbook": 70,
    "arsenal": 70,
    "premium_deck": 70,
    "starter": 70,
    "planechase": 70,
    "archenemy": 70,
    "box": 60,
    "duels": 60,
    "alchemy": 10,
    "art_series": 10,
    "memorabilia": 10,
    "minigame": 10,
    "promo": 10,
    "token": 10,
    "treasure_chest": 10,
    "vanguard": 10,
}
DEFAULT_SET_TYPE_PRIORITY = 50


def set_type_priority(item: dict) -> int:
    kind = str(item.get("set_type") or "").strip().lower()
    return SET_TYPE_PRIORITY.get(kind, DEFAULT_SET_TYPE_PRIORITY)


def preferred_released_set(items: list[dict]) -> dict | None:
    """The last-set label among `items`. Later released_at wins.

    On a shared date, a set loses to its parent when that parent is also
    a candidate, then a higher Scryfall set_type, then a set without a
    parent, then a larger card_count. The input order does not matter.
    """
    dated: list[dict] = []
    for item in items:
        if not isinstance(item, dict):
            continue
        code = str(item.get("code") or "").strip().lower()
        released = str(item.get("released_at") or "")
        if code and released:
            dated.append(item)
    if not dated:
        return None
    best_date = max(str(item.get("released_at") or "") for item in dated)
    group = [item for item in dated if str(item.get("released_at") or "") == best_date]
    codes = {str(item.get("code") or "").strip().lower() for item in group}
    narrowed = [
        item for item in group
        if str(item.get("parent_set_code") or "").strip().lower() not in codes
    ] or group
    narrowed.sort(
        key=lambda item: (
            -set_type_priority(item),
            1 if str(item.get("parent_set_code") or "").strip() else 0,
            -int(item.get("card_count") or 0),
            str(item.get("code") or "").strip().lower(),
        )
    )
    return narrowed[0]


def latest_released_set(
    sets: list[dict],
    today: str,
    present_codes: set[str] | None = None,
) -> dict[str, str]:
    """Newest paper set on or before today. Future previews are not the last set.

    When several released sets share that date, prefer the main set over
    tokens, promos, art series, and other secondary products.
    """
    candidates: list[dict] = []
    for item in released_paper_sets(sets, today):
        code = str(item.get("code") or "").strip().lower()
        if present_codes is not None and code not in present_codes:
            continue
        candidates.append(item)
    best = preferred_released_set(candidates)
    if not best:
        return {"name": "", "code": "", "date": ""}
    return {
        "name": str(best.get("name") or "").strip(),
        "code": str(best.get("code") or "").strip().lower(),
        "date": str(best.get("released_at") or ""),
    }


def new_paper_sets(sets: list[dict], version: str, today: str | None = None) -> list[str] | None:
    """Released paper codes that are newer than the catalog version and not in the future.

    None means the version is not a date, so the caller must not skip the build.
    A preview dated after `today` is omitted even when it is after the version.
    """
    cutoff = version_to_iso(version)
    if not cutoff:
        return None
    day = today or utc_today()
    found: list[str] = []
    for item in released_paper_sets(sets, day):
        code = str(item.get("code") or "").strip().lower()
        released = str(item.get("released_at") or "")
        if code and released > cutoff:
            found.append(code)
    return found


def bulk_source(entry: dict) -> tuple[str, str]:
    """`(url, kind)` with kind `json` (legacy array) or `jsonl` (one card per line)."""
    if not isinstance(entry, dict):
        raise SystemExit("bulk entry is not an object")
    legacy = entry.get("download_uri")
    if isinstance(legacy, str) and legacy.startswith("https://"):
        return legacy, "json"
    current = entry.get("jsonl_download_uri")
    if isinstance(current, str) and current.startswith("https://"):
        return current, "jsonl"
    raise SystemExit("bulk entry has neither download_uri nor jsonl_download_uri")


def open_bulk(path: Path):
    """Binary reader. Gzip is detected from the magic bytes, not the file name."""
    with path.open("rb") as handle:
        magic = handle.read(2)
    if magic == b"\x1f\x8b":
        return gzip.open(path, "rb")
    return path.open("rb")


def iter_cards_file(path: Path, kind: str):
    """Yield card objects from a Scryfall bulk file. `kind` is `json` or `jsonl`."""
    if kind == "jsonl":
        with open_bulk(path) as handle:
            for raw in handle:
                line = raw.strip()
                if not line:
                    continue
                yield json.loads(line)
        return
    if kind != "json":
        raise SystemExit(f"formato bulk sconosciuto: {kind}")
    import ijson

    with open_bulk(path) as handle:
        yield from ijson.items(handle, "item")


def search_set(session: requests.Session, set_code: str, pace: Pace) -> list[dict]:
    query = f"e:{set_code.lower()} lang:en game:paper unique:prints"
    url = f"{SCRYFALL}/cards/search?q={requests.utils.quote(query)}"
    cards: list[dict] = []
    while url:
        page = request_json(session, url, pace)
        cards.extend(page.get("data") or [])
        url = page.get("next_page") if page.get("has_more") else None
    return cards


def iter_bulk(session: requests.Session, pace: Pace, dest: Path):
    bulk = request_json(session, f"{SCRYFALL}/bulk-data", pace)
    entry = next((item for item in bulk.get("data") or [] if item.get("type") == "default_cards"), None)
    if entry is None:
        raise SystemExit("Scryfall bulk default_cards assente")
    url, kind = bulk_source(entry)
    log(f"Bulk default_cards {kind} {url}")
    download_file(session, url, dest, pace)
    yield from iter_cards_file(dest, kind)


def validate_saved_catalog(path: Path, previous_count: int) -> None:
    """Reload the file that would be uploaded. Raise before any publish."""
    embeddings, ids, _width = load_catalog(path)
    if embeddings.shape[0] < previous_count:
        raise SystemExit("validazione: il catalogo nuovo ha meno carte di quello pubblicato")
    if embeddings.shape[1] != EMBED_DIM or embeddings.dtype != np.float32:
        raise SystemExit("validazione: gli embedding non sono float32 a 128 dimensioni")
    if len(ids) != embeddings.shape[0] or len(set(ids)) != len(ids):
        raise SystemExit("validazione: gli id non coincidono con le righe")
    if not np.isfinite(embeddings).all():
        raise SystemExit("validazione: embedding non finiti")


def missing_cards(cards, known: set[str], set_code: str | None) -> list[dict]:
    wanted = set_code.lower() if set_code else None
    chosen: dict[str, dict] = {}
    for card in cards:
        if not paper_english(card):
            continue
        if wanted and str(card.get("set") or "").lower() != wanted:
            continue
        card_id = str(card.get("id") or "")
        if not card_id or card_id in known or card_id in chosen:
            continue
        chosen[card_id] = card
    return list(chosen.values())


def sanity(old_count: int, embeddings: np.ndarray, ids: list[str]) -> None:
    if embeddings.shape[0] < old_count:
        raise SystemExit("il catalogo nuovo ha meno righe del vecchio")
    if embeddings.shape[0] != len(ids):
        raise SystemExit("righe e id non coincidono")
    if embeddings.shape[1] != EMBED_DIM:
        raise SystemExit("dimensione embedding diversa da 128")
    if len(ids) != len(set(ids)):
        raise SystemExit("id duplicati")
    if not np.isfinite(embeddings).all():
        raise SystemExit("embedding non finiti")


def self_match(session_ort, input_name: str, vectors: np.ndarray, images: list[Image.Image]) -> None:
    for index, image in enumerate(images):
        fresh = embed_image(session_ort, input_name, image)
        score = float(np.dot(fresh, vectors[index]))
        if score < 0.999:
            raise SystemExit(f"self-match {score:.4f} sotto 0.999")


def embed_image(session_ort, input_name: str, image: Image.Image) -> np.ndarray:
    batch = preprocess(image)
    raw = session_ort.run(None, {input_name: batch})[0]
    vector = np.asarray(raw, dtype=np.float32).reshape(-1)
    if vector.shape[0] != EMBED_DIM:
        raise SystemExit(f"uscita ONNX di {vector.shape[0]} valori")
    return l2_normalize(vector)


def download_image(session: requests.Session, url: str, pace: Pace) -> Image.Image:
    pace.wait()
    response = session.get(url, timeout=120)
    response.raise_for_status()
    data = response.content
    image = Image.open(io.BytesIO(data))
    image.load()
    return image


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Accoda carte Magic nuove al catalogo Milo. Non pubblica.")
    parser.add_argument("--out-dir", type=Path, default=Path("tools/update_mtg_catalog/out"))
    parser.add_argument("--cache", type=Path, default=Path.home() / ".cache" / "scantrader")
    parser.add_argument("--set", dest="set_code", default="", help="Solo questo set, es. trk")
    parser.add_argument("--dry-run", action="store_true", help="Scrive i file in locale e non va oltre")
    parser.add_argument(
        "--force",
        action="store_true",
        help="Ricostruisce e valida anche se nessun set rilasciato è cambiato",
    )
    parser.add_argument("--index-url", default=INDEX_URL)
    parser.add_argument(
        "--with-metadata",
        action="store_true",
        help="Aggiunge gli array di metadati all'npz (spento fino alla release dell'app; vedi tools/gallery_metadata.py)",
    )
    args = parser.parse_args(argv)

    session = requests.Session()
    session.headers["User-Agent"] = USER_AGENT
    pace = Pace()
    started = time.time()

    log(f"Indice {args.index_url}")
    index = request_json(session, args.index_url, pace)
    entry = mtg_entry(index)
    current = str(entry.get("version") or "").strip()
    if not current:
        raise SystemExit("la riga mtg non ha version")
    log(f"Catalogo pubblicato {entry.get('url')} versione {current}")

    set_code = args.set_code.strip().lower() or None
    today = utc_today()
    sets_payload = request_json(session, f"{SCRYFALL}/sets", pace)
    upstream_sets = sets_payload.get("data") if isinstance(sets_payload, dict) else None
    if not isinstance(upstream_sets, list):
        raise SystemExit("Scryfall /sets senza data")
    released_codes = {
        str(item.get("code") or "").strip().lower()
        for item in released_paper_sets(upstream_sets, today)
    }
    if set_code and set_code not in released_codes:
        log(f"Il set {set_code} non è un set paper già uscito il {today}. Nessuna carta aggiunta.")
        args.out_dir.mkdir(parents=True, exist_ok=True)
        (args.out_dir / "update-result.json").write_text(
            json.dumps({
                "added": 0,
                "version": current,
                "unchanged": True,
                "skipped": True,
                "validated": False,
                "changed": False,
                "force": bool(args.force),
                "new_sets": [],
                "dry_run": bool(args.dry_run),
            }) + "\n",
            encoding="utf-8",
        )
        return 0
    log(f"Set paper usciti entro il {today}: {len(released_codes)}")

    catalog_path = args.cache / Path(str(entry["url"]).split("?")[0]).name
    download_file(session, entry["url"], catalog_path, pace, expected_sha=str(entry.get("sha256") or "") or None)
    old_embeddings, old_ids, width = load_catalog(catalog_path)
    known = set(old_ids)
    log(f"Catalogo locale {len(old_ids)} carte")
    want_metadata = gallery_metadata.metadata_enabled(args.with_metadata)
    meta_by_id: dict[str, dict] = {}
    if set_code:
        source = search_set(session, set_code, pace)
        log(f"Scryfall set:{set_code} {len(source)} carte inglesi paper")
    else:
        bulk_path = args.cache / "scryfall-default-cards.json"
        source = iter_bulk(session, pace, bulk_path)
    if want_metadata:
        # Old rows need their card data too. With --set the search covers one set,
        # so read the bulk for the rest.
        if set_code:
            for card in source:
                row = gallery_metadata.mtg_row(card) if isinstance(card, dict) else None
                if row:
                    meta_by_id[str(card.get("id") or "")] = row
            bulk_path = args.cache / "scryfall-default-cards.json"
            for card in iter_bulk(session, pace, bulk_path):
                if isinstance(card, dict) and card.get("id") and str(card["id"]) not in meta_by_id:
                    row = gallery_metadata.mtg_row(card)
                    if row:
                        meta_by_id[str(card["id"])] = row
        else:
            collected = []
            for card in source:
                collected.append(card)
                if isinstance(card, dict) and card.get("id"):
                    row = gallery_metadata.mtg_row(card)
                    if row:
                        meta_by_id[str(card["id"])] = row
            source = collected
    allowed = {set_code} if set_code else released_codes
    new_cards, drop_ids, present_codes, released_counts, known_counts = partition_catalog_cards(
        source, known, allowed,
    )
    refresh = sets_to_refresh(released_counts, known_counts)
    log(f"Set da aggiornare: {len(refresh)}. Carte da togliere (non ancora uscite): {len(drop_ids)}.")
    if not args.force and not new_cards and not drop_ids:
        log("Nessun set rilasciato è cambiato. Nessun file scritto.")
        args.out_dir.mkdir(parents=True, exist_ok=True)
        (args.out_dir / "update-result.json").write_text(
            json.dumps({
                "added": 0,
                "removed": 0,
                "version": current,
                "unchanged": True,
                "skipped": True,
                "validated": False,
                "changed": False,
                "force": False,
                "new_sets": [],
                "dry_run": bool(args.dry_run),
            }) + "\n",
            encoding="utf-8",
        )
        return 0

    if drop_ids:
        keep = [index for index, card_id in enumerate(old_ids) if card_id not in drop_ids]
        old_embeddings = old_embeddings[keep]
        old_ids = [old_ids[index] for index in keep]
        known = set(old_ids)
        log(f"Tolte {len(drop_ids)} carte di set non ancora usciti. Restano {len(old_ids)}.")

    latest = latest_released_set(upstream_sets, today, present_codes or None)
    latest_set_name = latest["name"]
    latest_set_code = latest["code"]
    latest_set_date = latest["date"]

    vectors: list[np.ndarray] = []
    added_ids: list[str] = []
    check_images: list[Image.Image] = []
    ort_session = None
    input_name = ""
    if new_cards:
        model_path = args.cache / "milo.onnx"
        download_file(session, MODEL_URL, model_path, pace, expected_sha=MODEL_SHA256)
        if sha256_file(model_path) != MODEL_SHA256:
            raise SystemExit("model.onnx sha256 diverso da MODEL_SHA256")
        log(f"Embedding di {len(new_cards)} carte nuove…")
        try:
            import onnxruntime as ort
        except ImportError:
            log("Manca onnxruntime. pip install -r tools/update_mtg_catalog/requirements.txt")
            return 1
        ort_session = ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])
        input_name = ort_session.get_inputs()[0].name
    for card in new_cards:
        url = front_image_url(card)
        if url is None:
            continue
        try:
            image = download_image(session, url, pace)
        except Exception as error:
            log(f"  salto {card.get('id')} immagine: {error}")
            continue
        try:
            vectors.append(embed_image(ort_session, input_name, image))
        except Exception as error:
            log(f"  salto {card.get('id')} embed: {error}")
            image.close()
            continue
        added_ids.append(str(card["id"]))
        if len(check_images) < 3:
            check_images.append(image.copy())
        image.close()
        if len(added_ids) % 25 == 0:
            log(f"  {len(added_ids)}/{len(new_cards)}")

    if not added_ids and not drop_ids and not args.force:
        log("Nessuna carta nuova incorporata.")
        return 0

    if added_ids:
        fresh = np.stack(vectors, axis=0).astype(np.float32)
        self_match(ort_session, input_name, fresh[: len(check_images)], check_images)
        for image in check_images:
            image.close()
        embeddings = np.concatenate([old_embeddings, fresh], axis=0)
        ids = old_ids + added_ids
    else:
        embeddings = old_embeddings
        ids = list(old_ids)
    sanity(len(old_ids), embeddings, ids)
    version = choose_version(current, latest_set_date or None, today)
    filename = f"milo1-scryfall-mtg-{version.replace('.', '-')}.npz"
    out_dir = args.out_dir
    out_dir.mkdir(parents=True, exist_ok=True)
    npz_path = out_dir / filename
    metadata = None
    if want_metadata:
        metadata = [meta_by_id.get(card_id) for card_id in ids]
        missing_meta = sum(1 for row in metadata if row is None)
        log(f"Metadati attivi: {len(metadata) - missing_meta}/{len(metadata)} carte con nome")
    save_catalog(npz_path, embeddings, ids, width, metadata)
    try:
        validate_saved_catalog(npz_path, len(old_ids))
    except SystemExit:
        npz_path.unlink(missing_ok=True)
        raise

    base_index = out_dir / "stcat-index-base.json"
    base_index.write_text(json.dumps(index, indent=2) + "\n", encoding="utf-8")
    new_index = out_dir / "stcat-index.json"
    publish = Path(__file__).resolve().parents[1] / "publish_stcat" / "publish_stcat.py"
    subprocess.run(
        [
            sys.executable,
            str(publish),
            "--version",
            version,
            "--name",
            "mtg=Magic",
            "--base",
            str(base_index),
            "--out",
            str(new_index),
            "--latest-set-name",
            latest_set_name,
            "--latest-set-code",
            latest_set_code,
            "--latest-set-date",
            latest_set_date,
            "--updated-at",
            today,
            f"mtg={npz_path}",
        ],
        check=True,
    )
    index_matches_catalog(new_index, "mtg", npz_path)
    elapsed = time.time() - started
    result = {
        "added": len(added_ids),
        "previous": len(old_ids),
        "total": len(ids),
        "version": version,
        "previous_version": current,
        "npz": str(npz_path),
        "bytes": npz_path.stat().st_size,
        "seconds": round(elapsed, 1),
        "unchanged": False,
        "dry_run": bool(args.dry_run),
        "set": set_code or "",
        "skipped": False,
        "validated": True,
        "changed": True,
        "force": bool(args.force),
        "removed": len(drop_ids),
        "new_sets": refresh,
    }
    (out_dir / "update-result.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    log(
        f"Aggiunte {len(added_ids)} carte. Totale {len(ids)}. "
        f"Versione {version}. File {npz_path.name} {npz_path.stat().st_size} byte. {elapsed:.0f}s."
    )
    if args.dry_run:
        log("Dry-run: nessun upload.")
    else:
        log("File pronti. L'upload, se previsto, lo fa il workflow con gh release upload --clobber.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
