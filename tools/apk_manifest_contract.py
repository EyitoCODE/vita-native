"""Validate the manifest inside the built APK, not only the source template."""
import re
import subprocess
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
APP = "dev.vitanative.library."
GAME = "org.projectnativ.app."
BUILDER_PERMISSIONS = {"FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "WAKE_LOCK"}
ELEMENT = re.compile(r"^( +)E: ([\w-]+) \(line=\d+\)$")
ATTRIBUTE = re.compile(
    r"^( +)A: (?:(http://schemas.android.com/apk/res/android):)?([\w-]+)"
    r"(?:\(0x[0-9a-fA-F]+\))?=(.*)$"
)


def parse_xmltree(dump):
    """Read AAPT2's own rendering of the final binary XML."""
    stack = []
    root = None
    for line in dump.splitlines():
        if not line.strip() or line.lstrip().startswith("N: "):
            continue
        if match := ELEMENT.fullmatch(line):
            indent, tag = match.groups()
            while stack and len(indent) <= stack[-1][0]:
                stack.pop()
            node = ET.Element(tag)
            if stack:
                stack[-1][1].append(node)
            elif root is None:
                root = node
            else:
                raise ValueError("Multiple roots in packaged APK manifest")
            stack.append((len(indent), node))
        elif match := ATTRIBUTE.fullmatch(line):
            if not stack or len(match[1]) <= stack[-1][0]:
                raise ValueError("Misplaced attribute in packaged APK manifest")
            _, android, name, value = match.groups()
            if value.startswith('"'):
                value = value.split('"', 2)[1]
            key = NS + name if android else name
            if key in stack[-1][1].attrib:
                raise ValueError(f"Duplicate packaged APK manifest attribute: {name}")
            stack[-1][1].set(key, value)
        else:
            raise ValueError("Unrecognized AAPT2 manifest output")
    if root is None or root.tag != "manifest":
        raise ValueError("AAPT2 did not return a packaged APK manifest")
    return root


def verify(root, *, package, hosted_title=None, builder=False, debuggable=True, prepared_baseline=False):
    def require(ok, message):
        if not ok:
            raise ValueError("Packaged APK manifest: " + message)

    require(root.get("package") == package, "application ID does not match build target")
    apps = root.findall("application")
    require(len(apps) == 1, "expected one application")
    app = apps[0]
    require(app.get(NS + "debuggable", "false") == ("true" if debuggable else "false"),
            "debuggable flag does not match build mode")
    require(app.get(NS + "process") in (None, package), "unexpected default application process")

    registered = {}
    for node in app:
        if node.tag not in {"activity", "activity-alias", "service", "provider", "receiver"}:
            continue
        name = node.get(NS + "name", "")
        require(bool(name), f"missing {node.tag} name")
        if name.startswith("."):
            name = package + name
        elif "." not in name:
            name = package + "." + name
        require(name not in registered, f"duplicate component {name}")
        registered[name] = node

    expected = {
        APP + "LibraryActivity": ("activity", "true", None),
        APP + "UpdateApkProvider": ("provider", "false", None),
        APP + "DriverZipProvider": ("provider", "false", None),
        APP + "QuickSettingsProvider": ("provider", "false", None),
    }
    if hosted_title:
        expected.update({
            APP + "GameRestartActivity": ("activity", "false", None),
            GAME + "SetupActivity": ("activity", "false", ":game"),
            GAME + "NativActivity": ("activity", "false", ":game"),
        })
    if builder:
        require(bool(hosted_title), "builder has no hosted runtime")
        expected.update({
            APP + "AndroidBuildActivity": ("activity", "false", None),
            APP + "AndroidBuildService": ("service", "false", None),
            APP + "PatchPlayActivity": ("activity", "false", ":patchgame"),
            GAME + "PatchedNativActivity": ("activity", "false", ":patchgame"),
        })
    if prepared_baseline:
        require(builder and hosted_title, "prepared baseline requires the hosted builder")
        expected[APP + "BuildBlankScreenActivity"] = ("activity", "false", None)
    for name, (kind, exported, process) in expected.items():
        node = registered.get(name)
        require(node is not None, f"missing {name}")
        require(node.tag == kind, f"{name} is not a {kind}")
        require(node.get(NS + "exported") == exported, f"{name} must set exported={exported}")
        require(node.get(NS + "process") == process, f"{name} is not in expected process {process or package}")
        if exported == "false":
            require(not node.findall("intent-filter"), f"{name} must not declare an intent filter")
        if name.startswith(GAME) and hosted_title:
            require(node.get(NS + "taskAffinity") == package + "." + hosted_title.lower(),
                    f"{name} has an incorrect hosted task affinity")
    require(registered.keys() == expected.keys(),
            f"unexpected components: {', '.join(sorted(registered.keys() - expected.keys()))}")
    if hosted_title:
        restart = registered[APP + "GameRestartActivity"]
        require(restart.get(NS + "excludeFromRecents") == "true", "restart activity must stay out of Recents")
    launcher = registered[APP + "LibraryActivity"]
    launcher_filters = [intent for intent in launcher.findall("intent-filter")
                        if any(node.get(NS + "name") == "android.intent.action.MAIN" for node in intent.findall("action"))
                        and any(node.get(NS + "name") == "android.intent.category.LAUNCHER"
                                for node in intent.findall("category"))]
    require(len(launcher_filters) == 1, "missing or duplicate library launcher entry")
    provider = registered[APP + "UpdateApkProvider"]
    require(provider.get(NS + "authorities") == package + ".updates"
            and provider.get(NS + "grantUriPermissions") == "true", "incorrect update-provider declaration")
    driver_zip = registered[APP + "DriverZipProvider"]
    require(driver_zip.get(NS + "authorities") == package + ".driver-zips"
            and driver_zip.get(NS + "grantUriPermissions") == "true", "incorrect driver ZIP provider declaration")
    settings = registered[APP + "QuickSettingsProvider"]
    require(settings.get(NS + "authorities") == package + ".quick-settings"
            and settings.get(NS + "grantUriPermissions") == "false", "incorrect quick-settings-provider declaration")
    permissions = {node.get(NS + "name") for node in root.findall("uses-permission")}
    require("android.permission.PACKAGE_USAGE_STATS" not in permissions, "unexpected usage access")
    builder_perms = {"android.permission." + name for name in BUILDER_PERMISSIONS}
    require(permissions & builder_perms == (builder_perms if builder else set()),
            "builder permission set does not match build mode")
    if builder:
        service = registered[APP + "AndroidBuildService"]
        require(service.get(NS + "foregroundServiceType") in ("dataSync", "0x00000001", "1"),
                "build service must declare dataSync")
        require(service.get(NS + "stopWithTask", "false") in ("false", "0x00000000", "0"),
                "build service must continue when the library task is removed")
    return set(expected)


def read_apk_manifest(aapt, apk):
    tree = subprocess.check_output([str(aapt), "dump", "xmltree", str(apk), "--file", "AndroidManifest.xml"],
                                   encoding="utf-8", timeout=30)
    return parse_xmltree(tree)


def verify_apk(aapt, apk, **expected):
    return verify(read_apk_manifest(aapt, apk), **expected)
