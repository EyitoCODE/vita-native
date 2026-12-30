"""Original synthetic shader identity and staged/archive binding tests."""
import hashlib
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import shader_cache_identity as shader


def digest(data):
    return hashlib.sha256(data).hexdigest()


class ShaderIdentityTest(unittest.TestCase):
    def setUp(self):
        self.data = {member: key.encode() for key, member in shader.APK_INPUTS.items()}
        self.hashes = {member: digest(data) for member, data in self.data.items()}

    def test_domain_separation(self):
        before = shader.identity(self.hashes)
        self.assertEqual(before, shader.identity({**self.hashes, "version": "97", "unrelated.java": "changed"}))
        for member in self.hashes:
            with self.subTest(member=member):
                self.assertNotEqual(before["identity"], shader.identity({**self.hashes, member: digest(b"new")})["identity"])
        v3={**self.hashes,"lib/arm64-v8a/libSDL3.so":digest(b"sdl") }
        self.assertNotEqual(before["identity"], shader.identity(v3, shader.FORMAT_SDL)["identity"])
        self.assertNotEqual(shader.identity(v3, shader.FORMAT_SDL)["identity"],shader.identity({**v3,"lib/arm64-v8a/libSDL3.so":digest(b"other")},shader.FORMAT_SDL)["identity"])
        with self.assertRaises(ValueError):
            shader.identity({})

    def test_staged_exact_binding(self):
        with tempfile.TemporaryDirectory() as folder:
            stage = Path(folder)
            for key, member in shader.APK_INPUTS.items():
                path = stage / key
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(self.data[member])
            bad = dict(self.hashes)
            bad[next(iter(bad))] = digest(b"tampered")
            with self.assertRaises(ValueError):
                shader.stage_marker(stage, bad)
            self.assertFalse((stage / shader.MARKER).exists())
            payload = dict(self.hashes)
            result = shader.stage_marker(stage, payload)
            marker = (stage / shader.MARKER).read_bytes()
            self.assertEqual(marker, (result["identity"] + "\n").encode())
            self.assertEqual(payload, {**self.hashes, shader.MARKER: digest(marker)})
            with self.assertRaises(ValueError):
                shader.stage_marker(stage, payload)

    def archive_read(self, entries):
        contents = io.BytesIO()
        with zipfile.ZipFile(contents, "w") as archive:
            for name,data in entries.items():
                archive.writestr(name,data)
        with zipfile.ZipFile(contents) as archive:
            return shader.archive_marker(archive)

    def test_archive_exact_binding_and_legacy(self):
        valid = shader.identity(self.hashes)
        marker = (valid["identity"] + "\n").encode()
        self.assertIsNone(self.archive_read(self.data))
        self.assertEqual(self.archive_read({**self.data, shader.MARKER: marker}), valid)
        for wrong in (b"0" * 64 + b"\n", marker.upper(), marker.rstrip()):
            with self.assertRaises(ValueError):
                self.archive_read({**self.data, shader.MARKER: wrong})
        with self.assertRaises(ValueError):
            self.archive_read({**self.data, next(iter(self.data)): b"tampered", shader.MARKER: marker})
        with self.assertRaises(ValueError):
            self.archive_read({shader.MARKER: marker})


if __name__ == "__main__":
    unittest.main()

