import json, unittest
from unittest.mock import Mock, patch
from urllib.error import HTTPError
import sync


class Test(unittest.TestCase):
    def setUp(self):
        self.tv = Mock()
        self.tv.old.return_value = [["Old", "Old title", "Director", "2001", "1-abc.jpg"]]
        self.movies = [
            [1, "A", "First", "Director", "2001"],
            [2, "B", "Second", "Director", "2002"],
        ]

    def test_images(self):
        base = dict(width=1920, height=1080, file_path="/still.jpg", iso_639_1=None)
        high = dict(base, width=3840, height=2160)
        self.assertEqual(sync.pick([base, high]), high)
        self.assertIsNone(
            sync.pick(
                [
                    dict(base, iso_639_1="en"),
                    dict(base, width=1200),
                    dict(base, file_path="/../a.jpg"),
                ]
            )
        )

    def test_failures(self):
        for err in [TimeoutError(), HTTPError("", 401, "", {}, None)]:
            with patch("sync.download", side_effect=err), self.assertRaises(SystemExit):
                sync.sync(self.tv, "secret", self.movies)
            self.tv.write.assert_not_called()
            self.tv.start.assert_not_called()

    def test_partial(self):
        with patch(
            "sync.download",
            side_effect=[TimeoutError(), ("2-def.jpg", b"abc", {"schema_version": 2})],
        ):
            sync.sync(self.tv, "secret", self.movies)
        name, data = self.tv.write.call_args.args
        self.assertEqual(name, "movies.json")
        self.assertEqual(json.loads(data)[0], self.tv.old.return_value[0])
        self.assertNotIn(b"secret", data)

    def test_no_token_on_cdn(self):
        item = dict(width=1920, height=1080, file_path="/abc.jpg")
        with patch(
            "sync.fetch",
            side_effect=[json.dumps(dict(backdrops=[item])), b"\xff\xd8\xff\xd9"],
        ) as fetch:
            sync.download(1, "secret")
            self.assertEqual(
                fetch.call_args.args, ("https://image.tmdb.org/t/p/original/abc.jpg",)
            )
