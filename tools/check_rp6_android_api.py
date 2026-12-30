"""Check direct Java library references after D8 against the pinned Android 35 API history.

This conservative check is for the RP6 baseline assembly, not a substitute for lint or ART.
It does not cover reflection, JNI, API-guarded Android framework calls or hidden APIs.
"""
import struct
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def references(dex):
    """Decode field and method ID tables of an APK just built by the local D8."""
    def table(header, fmt):
        n, start = struct.unpack_from("<II", dex, header)
        size = struct.calcsize("<" + fmt)
        if start + n * size > len(dex):
            raise ValueError("Invalid DEX table")
        return struct.iter_unpack("<" + fmt, dex[start:start + n * size])

    def string(pos):
        while dex[pos] >= 128:
            pos += 1
        return dex[pos + 1:dex.index(b"\0", pos + 1)].decode("ascii", errors="replace")

    strings = [string(pos) for pos, in table(56, "I")]
    types = [strings[i] for i, in table(64, "I")]

    def arguments(off):
        if not off:
            return ""
        n, = struct.unpack_from("<I", dex, off)
        return "".join(types[i] for i in struct.unpack_from(f"<{n}H", dex, off + 4))

    protos = ["(" + arguments(off) + ")" + types[t] for _, t, off in table(72, "III")]
    for header, kind in ((80, "field"), (88, "method")):
        for t, p, n in table(header, "HHI"):
            if types[t].startswith("Ljava/"):
                yield types[t][1:-1], kind, strings[n] + (protos[p] if kind == "method" else "")


def check(apk, api_xml, minimum=30):
    db = {row.get("name"): row for row in ET.parse(api_xml).iter("class")}

    def introduced(name, kind, member):
        row = db.get(name)
        if row is None:
            return None
        for node in row:
            if node.tag == kind and node.get("name") == member:
                return int(node.get("since", row.get("since")))
        for node in row:
            if node.tag in {"extends", "implements"}:
                version = introduced(node.get("name"), kind, member)
                if version is not None:
                    return version
        return None

    violations = []
    with ZipFile(apk) as archive:
        for filename in archive.namelist():
            if not (filename.startswith("classes") and filename.endswith(".dex")):
                continue
            for name, kind, member in references(archive.read(filename)):
                version = introduced(name, kind, member)
                # Inherited from the non-public AbstractStringBuilder, absent from api-versions.xml.
                if version is None and (name, member) == ("java/lang/StringBuilder", "setLength(I)V"):
                    continue
                if version is None or version > minimum:
                    violations.append(f"{name}.{member} (API {version or 'unknown'})")
    if violations:
        raise ValueError("Unsupported Java library references: " + ", ".join(sorted(set(violations))))
    print(f"Direct DEX java.* references checked against API {minimum}")
