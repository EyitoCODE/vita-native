"""One version check shared by source CI, APK assembly, and release inspection."""
from dataclasses import dataclass
import re
import xml.etree.ElementTree as ET

from apk_manifest_contract import NS

MAX_VERSION_CODE = 2_100_000_000
RELEASE_VERSION = re.compile(r"(0|[1-9][0-9]{0,8})[.](0|[1-9][0-9]{0,8})[.](0|[1-9][0-9]{0,8})")


@dataclass(frozen=True)
class AndroidVersion:
    code: int
    name: str

    @classmethod
    def read(cls, manifest):
        code = manifest.get(NS + "versionCode", "")
        name = manifest.get(NS + "versionName", "")
        if not re.fullmatch("[1-9][0-9]{0,9}", code) or int(code) > MAX_VERSION_CODE:
            raise ValueError("Android versionCode must be a positive decimal integer within the release limit.")
        if not name or name != name.strip() or name.startswith("@"):
            raise ValueError("Android versionName must be a nonempty literal.")
        if manifest.get(NS + "versionCodeMajor") is not None:
            raise ValueError("Vita Native uses one Android versionCode; versionCodeMajor is not supported.")
        return cls(int(code), name)


def source_version(manifest_path, gradle_path):
    expected = AndroidVersion.read(ET.parse(manifest_path).getroot())
    gradle = gradle_path.read_text(encoding="utf-8")
    for key, pattern, value in (
        ("versionCode", r"^[ \t]*versionCode[ \t]+([0-9]+)[ \t]*$", str(expected.code)),
        ("versionName", r"""^[ \t]*versionName[ \t]+(['"])([^'"]+)\1[ \t]*$""", expected.name),
    ):
        matches = list(re.finditer(pattern, gradle, re.M))
        if len(matches) != 1 or matches[0].groups()[-1] != value:
            raise ValueError(f"{key} differs between Gradle and AndroidManifest.xml or is not a unique literal.")
    return expected


def require_newer(code, baselines):
    if not baselines or any(not 1 <= value <= MAX_VERSION_CODE for value in baselines):
        raise ValueError("Supply each supported upgrade baseline as a positive --previous-version-code.")
    floor = max(baselines)
    if not floor < code <= MAX_VERSION_CODE:
        raise ValueError(f"Android versionCode {code} must be higher than the highest supplied upgrade baseline ({floor}).")


def verify_packaged_version(manifest, expected):
    actual = AndroidVersion.read(manifest)
    if actual != expected:
        raise ValueError(f"Packaged APK version {actual.name} ({actual.code}) does not match source "
                         f"{expected.name} ({expected.code}).")
