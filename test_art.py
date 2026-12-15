import io
import unittest
from unittest.mock import patch

import art


class ArtTests(unittest.TestCase):
    def setUp(self):
        self.config = art.read(art.ROOT / "docs/moods.example.json", {})
        self.config["defaults"].update(min_works=1, min_items=1)
        self.config["moods"].append(
            {
                "id": "extra",
                "en": "Extra",
                "queries": ["garden"],
                "terms": ["quiet lake"],
                "review_required": False,
            }
        )
        self.item = {
            "image_id": "a" * 64,
            "work_id": "met:1",
            "provider": "met",
            "title": "Quiet  Lake",
        }

    def test_permissions(self):
        raw = {
            "objectName": "Painting",
            "title": "Lake",
            "primaryImage": "https://images.metmuseum.org/l.jpg",
        }
        self.assertIsNone(art.metadata("met", 1, raw))
        self.assertIsNone(art.metadata("met", 1, dict(raw, isPublicDomain=1)))
        self.assertIsNone(
            art.metadata("met", 1, dict(raw, isPublicDomain=True, objectName="Vase"))
        )
        self.assertIsNone(art.metadata("aic", 1, {"data": {"image_id": "abc"}}))
        with self.assertRaises(ValueError):
            art.request("https://images.metmuseum.org.example.org/file")
        with self.assertRaises(ValueError):
            art.request("http://www.artic.edu/file")

    def test_rules(self):
        mood = self.config["moods"][-1]
        self.assertTrue(art.evidence(self.item, mood)[1])
        for title in ("garden", "quiet lakes", "quiet lakefront"):
            self.assertFalse(art.evidence(dict(self.item, title=title), mood)[1])
        self.assertFalse(art.evidence(self.item, dict(mood, exclude_terms=["lake"]))[1])
        self.assertTrue(
            art.evidence(
                dict(
                    self.item, title="", tags="quiet lake", description="a quiet lake"
                ),
                mood,
            )[1]
        )
        groups, _ = art.curate(self.config, [self.item], {})
        self.assertEqual(groups[0]["id"], "extra")
        rules = {"a" * 64: {"exclude": ["extra"]}}
        for _ in range(2):
            self.assertFalse(art.curate(self.config, [self.item], rules)[0])
        rules["a" * 64]["include"] = ["extra"]
        with self.assertRaises(ValueError):
            art.curate(self.config, [self.item], rules)

    def test_manual_per_still(self):
        film = dict(self.item, provider="tmdb", work_id="tmdb:2", title="Courtyard")
        items = [film, dict(film, image_id="b" * 64)]
        self.assertFalse(art.curate(self.config, items, {})[0])
        groups, _ = art.curate(
            self.config,
            items,
            {"a" * 64: {"include": ["nostalgia"]}, "b" * 64: {"include": ["extra"]}},
        )
        self.assertEqual([g["ids"] for g in groups], [["a" * 64], ["b" * 64]])
        self.assertFalse(
            art.curate(self.config, [dict(self.item, title="Courtyard")], {})[0]
        )

    def test_limits(self):
        items = [{"work_id": k, "image_id": i} for i, k in enumerate("aaabbc")]
        limits = {"min_works": 3, "min_items": 4, "max_items_per_work": 2}
        self.assertEqual(art.arrange(items, limits), [0, 3, 1, 4, 5])
        self.assertFalse(art.arrange(items[:-1], limits))

    def test_offline_cache(self):
        state = {"art": {"met:1": self.item}, "pages": {}, "seen": ["met:1"]}
        with (
            patch("art.read", return_value=state),
            patch("art.search", side_effect=TimeoutError()),
            patch("art.write") as write,
        ):
            self.assertEqual(art.discover(self.config, ["extra"]), state)
            write.assert_not_called()

    def test_jpeg(self):
        from PIL import Image

        out = io.BytesIO()
        Image.new("RGB", (1200, 2400)).save(out, "JPEG")
        with Image.open(io.BytesIO(art.jpeg(out.getvalue()))) as im:
            self.assertEqual(im.size, (540, 1080))
        with self.assertRaises(OSError):
            art.jpeg(b"<html>Not a JPEG</html>")
