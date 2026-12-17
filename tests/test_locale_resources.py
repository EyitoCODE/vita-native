"""Check parity of the app's default and German Android UI resources."""
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

RES = Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "res"
SPECIFIER = re.compile(
    r"%%|%n|%(?:(?P<index>[1-9][0-9]*)\$)?(?P<flags>[-#+ 0,(<]*)[0-9]*(?:\.[0-9]+)?"
    r"(?P<kind>[tT][a-zA-Z]|[bBhHsScCdoxXeEfgGaA])"
)


def arguments(value):
    text = "".join(value.itertext())
    # Match argument positions, not text order. Java Formatter numbers implicit
    # arguments separately from explicit indexes and supports reuse via '<'.
    found = set()
    ordinary, previous = 0, None
    for match in SPECIFIER.finditer(text):
        kind = match["kind"]
        if not kind:
            continue
        if "<" in match["flags"]:
            if previous is None:
                raise ValueError("Formatter reuses an argument before its first use")
            index = previous
        elif match["index"]:
            index = int(match["index"])
        else:
            ordinary += 1
            index = ordinary
        previous = index
        kind = "t" + kind[1:] if kind[0] in "tT" else kind.lower()
        found.add((index, kind))
    return found


class LocaleResourcesTest(unittest.TestCase):
    def read(self, folder):
        items = {}
        for item in ET.parse(RES / folder / "strings.xml").getroot():
            if item.tag not in {"string", "plurals"}:
                continue
            key = item.tag, item.attrib["name"]
            self.assertNotIn(key, items)
            items[key] = item
        return items

    def quantities(self, node):
        forms = {}
        for item in node.findall("item"):
            quantity = item.attrib["quantity"]
            self.assertIn(quantity, {"zero", "one", "two", "few", "many", "other"})
            self.assertNotIn(quantity, forms)
            forms[quantity] = item
        self.assertIn("other", forms)
        return forms

    def test_locale_keys_formats_and_plurals(self):
        default = {key: node for key, node in self.read("values").items()
                   if node.get("translatable") != "false"}
        german = self.read("values-de")
        self.assertEqual(default.keys(), german.keys())
        for key, source in default.items():
            with self.subTest(resource=key):
                localized = german[key]
                if key[0] == "string":
                    self.assertTrue("".join(localized.itertext()).strip())
                    self.assertEqual(source.get("formatted"), localized.get("formatted"))
                    if source.get("formatted") != "false":
                        self.assertEqual(arguments(source), arguments(localized))
                else:
                    source_forms = self.quantities(source)
                    local_forms = self.quantities(localized)
                    # The app's English and German cardinals both use one and other.
                    self.assertEqual(source_forms.keys(), local_forms.keys())
                    for quantity in local_forms:
                        self.assertTrue("".join(local_forms[quantity].itertext()).strip())
                        self.assertEqual(arguments(source_forms[quantity]), arguments(local_forms[quantity]))

    def test_formatter_distinguishes_position_and_type(self):
        as_node = lambda text: ET.fromstring(f"<string>{text}</string>")
        self.assertEqual(arguments(as_node("%1$s %2$d %%")), {(1, "s"), (2, "d")})
        self.assertEqual(arguments(as_node("%2$d %1$s")), {(1, "s"), (2, "d")})
        self.assertEqual(arguments(as_node("%1$s %2$d")), arguments(as_node("%s %d%%")))
        self.assertEqual(arguments(as_node("%1$s %1$S")), arguments(as_node("%s %&lt;S")))
        self.assertNotEqual(arguments(as_node("%1$tm")), arguments(as_node("%1$tM")))
        self.assertNotEqual(arguments(as_node("%1$.1f")), arguments(as_node("%1$s")))
        self.assertNotEqual(arguments(as_node("%1$s %2$d")), arguments(as_node("%1$d %2$s")))
