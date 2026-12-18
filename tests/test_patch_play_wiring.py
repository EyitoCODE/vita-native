"""Check the generated Activity wiring against the pinned local exporter and SDL archive."""
from argparse import ArgumentParser
from pathlib import Path
from tempfile import TemporaryDirectory
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from hosted_android import NS, stage_java, add_activities


def verify(exporter, sdl):
    manifest = ET.fromstring('<manifest package="dev.vitanative.fixture"><application/></manifest>')
    add_activities(manifest, "builder", title="PCSF00024", label="Fixture", builder=True)
    activities = {a.attrib[NS + "name"]: a.attrib for a in manifest.findall("./application/activity")}
    for name in (".PatchPlayActivity", "org.projectnativ.app.PatchedNativActivity"):
        assert activities[name][NS + "exported"] == "false"
        assert activities[name][NS + "process"] == ":patchgame"
    assert activities["org.projectnativ.app.NativActivity"][NS + "process"] == ":game"
    audit = {}
    with TemporaryDirectory() as tmp:
        sources, _ = stage_java(exporter, sdl, Path(tmp), title="PCSF00024",
                                module="libvitanative_pcsf00024.so", split=True, audit=audit)
        source = {p.name: p.read_text(encoding="utf-8") for p in sources}
    assert audit["split_runtime"]
    assert audit["android_rewrites"]["patch-ticket-before-native"] == {"file": "NativActivity.java", "matches": 1}
    assert audit["android_rewrites"]["sdl-stop-before-native"] == {"file": "SDLActivity.java", "matches": 1}
    assert audit["input_sha256"]["runtime/platform/android/NativActivity.java"] != audit["generated_sha256"]["exporter/NativActivity.java"]
    assert audit["sdl_version"] == "3.4.16"
    nativ = source["NativActivity.java"]
    patched_create = nativ[nativ.index("if (this instanceof PatchedNativActivity)") : nativ.index("try { prepare(); }")]
    assert "PatchPlayActivity.take" in patched_create and "stopBeforeSDL = true" in patched_create
    assert "prepareDriver()" not in patched_create and "ShaderCache" not in patched_create
    assert "return;" in patched_create
    load = nativ[nativ.index("public void loadLibraries()") : nativ.index("var saves = new")]
    assert load.index("if (patchedGame == null || stopBeforeSDL)") < load.index("super.loadLibraries()")
    assert "return;" in load
    sdl_activity = source["SDLActivity.java"]
    body = sdl_activity[sdl_activity.index("protected void onCreate("):]
    assert body.index("super.onCreate(savedInstanceState)") < body.index("if (vitaStopBeforeSDL())")
    assert body.index("if (vitaStopBeforeSDL())") < body.index("nativeAllowRecreateActivity()") < body.index("loadLibraries()")
    stop = body[body.index("if (vitaStopBeforeSDL())") : body.index("nativeAllowRecreateActivity()")]
    assert "return;" in stop
    print("Patched Activity wiring passed: private process, one-use handoff, stop-before-native, no stock startup callbacks.")


if __name__ == "__main__":
    parser = ArgumentParser()
    parser.add_argument("--exporter", type=Path, required=True)
    parser.add_argument("--sdl", type=Path, required=True)
    args = parser.parse_args()
    verify(args.exporter.resolve(), args.sdl.resolve())
