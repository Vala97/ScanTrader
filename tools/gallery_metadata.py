"""Optional gallery metadata for ScanTrader catalogs.

The .stcat stays version 1. Metadata is appended after the ids:

    b"META1", int32 big-endian count (== catalog count),
    count records in id order:
      byte present (0 or 1),
      if 1: name, set, set name, collector number, image URL,
      each as uint16 big-endian UTF-8 length + bytes.

A Magic .npz instead gets one extra deflated entry, gallery_meta.bin,
holding the same META1 block. (An earlier unreleased build wrote five
unicode arrays meta_*; the app still reads those.)

Writing metadata is OFF by default (WRITE_GALLERY_METADATA = False), so the
daily catalog workflows keep publishing the current format until the flag is
turned on on purpose, after the app release. A script can also pass
--with-metadata for a local build.
"""

from __future__ import annotations

import struct

# Flip to True only after the app that reads metadata is released and the
# catalog republish is approved. The daily workflows do not override it.
WRITE_GALLERY_METADATA = False

MARKER = b"META1"
FIELDS = ("name", "set", "set_name", "number", "image")
NPZ_ARRAYS = ("meta_names", "meta_sets", "meta_set_names", "meta_numbers", "meta_images")
NPZ_META_ENTRY = "gallery_meta.bin"


def metadata_enabled(cli_flag: bool = False) -> bool:
    return bool(WRITE_GALLERY_METADATA or cli_flag)


def _pack_str(value: str) -> bytes:
    raw = (value or "").encode("utf-8")
    if len(raw) > 65535:
        raw = raw[:65535]
        while raw and (raw[-1] & 0xC0) == 0x80:
            raw = raw[:-1]
    return struct.pack(">H", len(raw)) + raw


def encode_block(rows: list[dict | None], count: int) -> bytes:
    if len(rows) != count:
        raise ValueError(f"metadata rows {len(rows)} != count {count}")
    out = bytearray(MARKER)
    out += struct.pack(">i", count)
    for row in rows:
        if not row or not str(row.get("name") or "").strip():
            out.append(0)
            continue
        out.append(1)
        for field in FIELDS:
            out += _pack_str(str(row.get(field) or ""))
    return bytes(out)


def decode_block(data: bytes, count: int) -> list[dict | None] | None:
    """Rows after the ids, or None when there is no valid block."""
    if not data.startswith(MARKER):
        return None
    offset = len(MARKER)
    if offset + 4 > len(data):
        return None
    (block_count,) = struct.unpack_from(">i", data, offset)
    offset += 4
    if block_count != count:
        return None
    rows: list[dict | None] = []
    try:
        for _ in range(count):
            flag = data[offset]
            offset += 1
            if flag == 0:
                rows.append(None)
                continue
            if flag != 1:
                return None
            values = []
            for _field in FIELDS:
                (n,) = struct.unpack_from(">H", data, offset)
                offset += 2
                values.append(data[offset:offset + n].decode("utf-8"))
                offset += n
            rows.append(dict(zip(FIELDS, values)))
    except (IndexError, struct.error, UnicodeDecodeError):
        return None
    return rows


def ids_end_offset(data: bytes) -> int:
    """Offset just after the id block of a version 1 .stcat."""
    magic = b"STCAT10\x00"
    if not data.startswith(magic):
        raise ValueError("not an STCAT10 file")
    offset = len(magic)
    version, count, dim = struct.unpack_from(">iii", data, offset)
    offset += 12
    if version != 1:
        raise ValueError(f"unexpected stcat version {version}")
    offset += count * dim * 4
    for _ in range(count):
        (n,) = struct.unpack_from(">H", data, offset)
        offset += 2 + n
    return offset


def read_metadata(path) -> list[dict | None] | None:
    from pathlib import Path

    data = Path(path).read_bytes()
    end = ids_end_offset(data)
    magic_offset = 8
    _version, count, _dim = struct.unpack_from(">iii", data, magic_offset)
    return decode_block(data[end:], count)


def pokemon_row(card: dict, set_names: dict[str, str]) -> dict | None:
    """TCGdex card (list brief or full card) to a metadata row."""
    cid = str(card.get("id") or "")
    name = str(card.get("name") or "").strip()
    if not cid or not name:
        return None
    set_id = cid.split("-", 1)[0]
    local = str(card.get("localId") or "").strip() or (cid.split("-", 1)[1] if "-" in cid else "")
    image = str(card.get("image") or "").rstrip("/")
    return {
        "name": name,
        "set": set_id,
        "set_name": set_names.get(set_id, ""),
        "number": local,
        "image": f"{image}/low.webp" if image else "",
    }


def mtg_image_url(card: dict) -> str:
    def pick(uris) -> str | None:
        if not isinstance(uris, dict):
            return None
        for key in ("normal", "large", "small", "art_crop"):
            url = uris.get(key)
            if isinstance(url, str) and url.startswith("https://"):
                return url
        return None

    url = pick(card.get("image_uris"))
    if url:
        return url
    faces = card.get("card_faces") or []
    if faces and isinstance(faces[0], dict):
        url = pick(faces[0].get("image_uris"))
        if url:
            return url
    cid = str(card.get("id") or "")
    if len(cid) >= 2:
        return f"https://cards.scryfall.io/normal/front/{cid[0]}/{cid[1]}/{cid}.jpg"
    return ""


def mtg_row(card: dict) -> dict | None:
    name = str(card.get("name") or "").strip()
    if not name:
        return None
    return {
        "name": name,
        "set": str(card.get("set") or "").strip().lower(),
        "set_name": str(card.get("set_name") or "").strip(),
        "number": str(card.get("collector_number") or "").strip(),
        "image": mtg_image_url(card),
    }
