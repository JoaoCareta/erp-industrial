import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.error import URLError

from public_release import confirmed, verify


class PublicReleaseTest(unittest.TestCase):
    @patch("public_release.fetch")
    def test_cdn_markup_is_allowed_but_changed_assets_are_rejected(self, fetch):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "assets").mkdir()
            (root / "assets/app.js").write_bytes(b"app")
            (root / "index.html").write_text('<script src="/assets/app.js"></script>')
            responses = [b'{"ready":true}', b'{"issuer":"https://mundoeduk.lufan.com.br/auth/realms/industrial"}',
                         b'<script src="/cdn/loader.js"></script><script src="/assets/app.js"></script>']
            fetch.side_effect = responses + [b"app"]
            verify(root)
            fetch.side_effect = responses + [b"stale"]
            with self.assertRaisesRegex(ValueError, "app.js"):
                verify(root)

    @patch("public_release.fetch")
    def test_public_release_requires_directory_configuration_in_the_running_api(self, fetch):
        for readiness in (b'{"ready":false}', b'{"ready":1}', b'{"migrations":3}',
                          b'{"migrations":3,"directoryConfigured":false}', b'{"migrations":3,"directoryConfigured":1}'):
            with self.subTest(readiness=readiness), self.assertRaisesRegex(ValueError, "directory|not ready"):
                fetch.side_effect = [readiness]
                verify(Path("."))

    @patch("public_release.time.sleep")
    @patch("public_release.fetch")
    def test_only_the_expected_receipt_confirms_and_the_wait_has_an_end(self, fetch, sleep):
        fetch.side_effect = [URLError("reiniciando"), b"<html>", b'{"proof":"antiga"}', b'{"proof":"esperada"}']
        self.assertTrue(confirmed("esperada", 60))
        self.assertEqual(fetch.call_count, 4)
        fetch.side_effect = None
        fetch.return_value = b'{"proof":"outra"}'
        self.assertFalse(confirmed("esperada", 0))


if __name__ == "__main__":
    unittest.main()
