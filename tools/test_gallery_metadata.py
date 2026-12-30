"""Gallery metadata format, writers, and the publish gate. No network."""

import io
import struct
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

import numpy as np

TOOLS = Path(__file__).resolve().parent
sys.path.insert(0, str(TOOLS))
sys.path.insert(0, str(TOOLS / "update_pokemon_catalog"))
sys.path.insert(0, str(TOOLS / "update_mtg_catalog"))
sys.path.insert(0, str(TOOLS / "build_pokemon_stcat"))

import gallery_metadata  # noqa: E402
import update_pokemon_catalog as pokemon  # noqa: E402
import update_mtg_catalog as mtg  # noqa: E402
import build_pokemon_stcat as builder  # noqa: E402

MAGIC = b"STCAT10\x00"


def legacy_bytes(ids, vectors):
    out = io.BytesIO()
    out.write(MAGIC)
    out.write(struct.pack(">iii", 1, len(ids), 128))
    for v in vectors.reshape(-1):
        out.write(struct.pack(">f", float(v)))
    for cid in ids:
        raw = cid.encode()
        out.write(struct.pack(">H", len(raw)))
        out.write(raw)
    return out.getvalue()


class GateTests(unittest.TestCase):
    def test_metadata_is_off_by_default(self):
        self.assertFalse(gallery_metadata.WRITE_GALLERY_METADATA)
        self.assertFalse(gallery_metadata.metadata_enabled())
        self.assertTrue(gallery_metadata.metadata_enabled(True))

    def test_workflows_do_not_enable_metadata(self):
        for name in ("update-mtg-catalog.yml", "update-pokemon-catalog.yml"):
            text = (TOOLS.parent / ".github" / "workflows" / name).read_text()
            self.assertNotIn("--with-metadata", text)


class StcatTests(unittest.TestCase):
    def setUp(self):
        self.ids = ["base1-1", "base1-2"]
        self.vectors = np.eye(2, 128, dtype=np.float32)

    def test_writer_without_metadata_matches_old_format(self):
        with tempfile.TemporaryDirectory() as d:
            for module in (pokemon, builder):
                path = Path(d) / f"{module.__name__}.stcat"
                module.write_stcat(path, self.ids, self.vectors)
                self.assertEqual(legacy_bytes(self.ids, self.vectors), path.read_bytes())
                ids, _ = pokemon.read_stcat(path)
                self.assertEqual(self.ids, ids)
                self.assertIsNone(gallery_metadata.read_metadata(path))

    def test_writer_with_metadata_keeps_version_1_and_old_prefix(self):
        rows = [
            {"name": "Alakazam", "set": "base1", "set_name": "Base Set", "number": "1", "image": "https://x/1/low.webp"},
            None,
        ]
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.stcat"
            pokemon.write_stcat(path, self.ids, self.vectors, rows)
            data = path.read_bytes()
            old = legacy_bytes(self.ids, self.vectors)
            self.assertEqual(old, data[: len(old)])
            self.assertEqual(1, struct.unpack_from(">i", data, 8)[0])
            ids, vectors = pokemon.read_stcat(path)
            self.assertEqual(self.ids, ids)
            np.testing.assert_array_equal(self.vectors, vectors)
            self.assertEqual(rows[0], gallery_metadata.read_metadata(path)[0])
            self.assertIsNone(gallery_metadata.read_metadata(path)[1])

    def test_old_file_reads_as_no_metadata(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "old.stcat"
            path.write_bytes(legacy_bytes(self.ids, self.vectors))
            self.assertIsNone(gallery_metadata.read_metadata(path))
            ids, _ = pokemon.read_stcat(path)
            self.assertEqual(self.ids, ids)

    def test_truncated_block_is_ignored(self):
        rows = [{"name": "A"}, {"name": "B"}]
        block = gallery_metadata.encode_block(rows, 2)
        self.assertIsNone(gallery_metadata.decode_block(block[:-3], 2))
        self.assertIsNone(gallery_metadata.decode_block(block, 3))

    def test_pokemon_rows_from_tcgdex_list(self):
        cards = [{"id": "base1-58", "localId": "58", "name": "Pikachu", "image": "https://assets.tcgdex.net/en/base/base1/58"}]
        rows = pokemon.pokemon_metadata_rows(["base1-58", "sv1-1"], cards, [{"id": "base1", "name": "Base Set"}])
        self.assertEqual(
            {"name": "Pikachu", "set": "base1", "set_name": "Base Set", "number": "58",
             "image": "https://assets.tcgdex.net/en/base/base1/58/low.webp"},
            rows[0],
        )
        self.assertIsNone(rows[1])


class MtgNpzTests(unittest.TestCase):
    def test_without_metadata_only_two_arrays(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "m.npz"
            mtg.save_catalog(path, np.eye(1, 128, dtype=np.float32), ["abc"], 36)
            with zipfile.ZipFile(path) as z:
                self.assertEqual(["embeddings.npy", "card_ids.npy"], z.namelist())

    def test_with_metadata_adds_compact_block_old_loader_ignores(self):
        rows = [gallery_metadata.mtg_row({
            "id": "0000419b-0bba-4488-8f7a-6194544ce91e",
            "name": "Lightning Bolt",
            "set": "LEA",
            "set_name": "Limited Edition Alpha",
            "collector_number": "161",
            "image_uris": {"normal": "https://cards.scryfall.io/normal/front/0/0/x.jpg"},
        }), None]
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "m.npz"
            mtg.save_catalog(path, np.eye(2, 128, dtype=np.float32), ["a", "b"], 36, rows)
            embeddings, ids, _ = mtg.load_catalog(path)
            self.assertEqual(["a", "b"], ids)
            self.assertEqual((2, 128), embeddings.shape)
            with zipfile.ZipFile(path) as z:
                self.assertEqual(["embeddings.npy", "card_ids.npy", "gallery_meta.bin"], z.namelist())
                info = z.getinfo("gallery_meta.bin")
                self.assertEqual(zipfile.ZIP_DEFLATED, info.compress_type)
                block = z.read("gallery_meta.bin")
            decoded = gallery_metadata.decode_block(block, 2)
            self.assertEqual("Lightning Bolt", decoded[0]["name"])
            self.assertEqual("lea", decoded[0]["set"])
            self.assertEqual("Limited Edition Alpha", decoded[0]["set_name"])
            self.assertEqual("161", decoded[0]["number"])
            self.assertEqual("https://cards.scryfall.io/normal/front/0/0/x.jpg", decoded[0]["image"])
            self.assertIsNone(decoded[1])

    def test_compact_block_does_not_pad_to_the_longest_string(self):
        long_url = "https://cards.scryfall.io/normal/front/" + "x" * 400 + ".jpg"
        rows = [{"name": "A", "set": "s", "set_name": "S", "number": "1", "image": long_url}]
        rows += [{"name": "B", "set": "s", "set_name": "S", "number": str(i), "image": "https://i/x.jpg"} for i in range(200)]
        ids = [f"id-{i}" for i in range(len(rows))]
        with tempfile.TemporaryDirectory() as d:
            plain = Path(d) / "plain.npz"
            meta = Path(d) / "meta.npz"
            mtg.save_catalog(plain, np.eye(len(ids), 128, dtype=np.float32), ids, 36)
            mtg.save_catalog(meta, np.eye(len(ids), 128, dtype=np.float32), ids, 36, rows)
            # Padded UTF-32 arrays would cost at least 200 * len(long_url) * 4 bytes for images alone.
            self.assertLess(meta.stat().st_size - plain.stat().st_size, 200 * len(long_url))
            with zipfile.ZipFile(meta) as z:
                decoded = gallery_metadata.decode_block(z.read("gallery_meta.bin"), len(ids))
            self.assertEqual(long_url, decoded[0]["image"])
            self.assertEqual([r["number"] for r in rows], [r["number"] for r in decoded])

    def test_double_faced_image_fallback(self):
        row = gallery_metadata.mtg_row({
            "id": "ab12",
            "name": "A // B",
            "set": "xxx",
            "collector_number": "1",
            "card_faces": [{"image_uris": {"normal": "https://cards.scryfall.io/normal/front/a.jpg"}}],
        })
        self.assertEqual("https://cards.scryfall.io/normal/front/a.jpg", row["image"])
        row = gallery_metadata.mtg_row({"id": "ab12", "name": "C", "set": "xxx", "collector_number": "2"})
        self.assertEqual("https://cards.scryfall.io/normal/front/a/b/ab12.jpg", row["image"])


if __name__ == "__main__":
    unittest.main()
