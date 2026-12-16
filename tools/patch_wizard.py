#!/usr/bin/env python3
"""Offline desktop wizard for authoring Vita Native community patches."""
from dataclasses import dataclass
import json
from pathlib import Path
import sys
from concurrent.futures import ThreadPoolExecutor

if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from tools import game_patch as patch
from tools import patch_bundle, patch_catalog as catalog


@dataclass(frozen=True)
class Details:
    game: str
    game_slug: str
    name: str
    patch_id: str
    description: str
    kind: str
    contributor: str
    region: str
    title_id: str
    version: str
    app_version: str

    def target(self):
        return patch_bundle.target_info(self.title_id, self.version, self.app_version, self.region)

    def validate(self):
        self.target()
        catalog.require(catalog.slug(self.game_slug) and catalog.slug(self.patch_id),
                        "Use lowercase hyphenated IDs, such as gravity-rush and fps-60-r1.")
        catalog.require(all(catalog.label(v) for v in (self.game, self.name, self.description)),
                        "Enter a game name, patch name, and a short plain-text description.")
        catalog.require(self.kind in catalog.KINDS, "Choose a patch type.")
        catalog.require(catalog.match(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?", self.contributor),
                        "Enter a GitHub username without the @ sign.")

    @property
    def catalog_folder(self):
        return f"patches/games/{self.game_slug}/{self.patch_id}"


@dataclass(frozen=True)
class Preview:
    details: Details
    raw: bytes

    def text(self, limit=24):
        payload = patch.decode_payload(self.raw)
        edits = payload["edits"]
        changed = sum(len(before) // 2 for _, before, _ in edits)
        d = self.details
        lines = [f"{d.game} / {d.name}", f"{d.region} / {d.title_id} / {d.version} / {d.app_version}",
                 f"{len(edits)} edit ranges, {changed} changed bytes; verified against the selected original.",
                 "This verifies the files, not gameplay.", "",
                 "Original SHA-256: " + payload["source_sha256"],
                 "Edited SHA-256: " + payload["output_sha256"],
                 "Patch SHA-256: " + patch.digest(self.raw), "",
                 "File offset     Original bytes -> Replacement bytes"]
        for offset, before, after in edits[:limit]:
            lines.append(f"0x{offset:08x}      {before} -> {after}")
        if len(edits) > limit:
            lines.append(f"... {len(edits) - limit} more ranges in the exported JSON.")
        return "\n".join(lines)


def create_preview(details, original, edited):
    details.validate()
    return Preview(details, patch.create(details.patch_id, patch.read_elf(original), patch.read_elf(edited)))


def export_preview(preview, parent):
    """Write only generated files in a new named folder; do not reread the two ELFs."""
    d = preview.details
    d.validate()
    payload = patch.decode_payload(preview.raw)
    list(catalog.payload_edits(payload))
    catalog.require(payload["id"] == d.patch_id, "Patch metadata changed. Preview again.")
    portable = patch_bundle.make_bundle(preview.raw, d.target())
    catalog.require(parent.is_dir(), "Choose an existing parent folder.")
    out = parent / (d.game_slug + "-" + d.patch_id + "-submission")
    out.mkdir(exist_ok=False)
    folder = out / d.catalog_folder
    (folder / "variants").mkdir(parents=True, exist_ok=False)
    target = {**d.target(), "variant": d.patch_id, "source_sha256": payload["source_sha256"],
              "evidence": "patch-verified", "availability": "review-only"}
    manifest = {"schema": 1, "game": d.game, "name": d.name, "description": d.description,
                "kind": d.kind, "contributors": [d.contributor], "experimental": True, "targets": [target]}
    files = {
        out / (d.patch_id + ".vnpatch"): portable,
        folder / "manifest.json": (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode("utf-8"),
        folder / "variants" / (d.patch_id + ".json"): preview.raw,
        folder / "TESTING.md": (
            f"# {d.game}: {d.name}\n\n"
            "DRAFT: Fill out the sections below, then remove this line before submitting.\n\n"
            f"- Target: {d.region}, {d.title_id}, VERSION {d.version}, APP_VER {d.app_version}\n"
            f"- Patch bytes verified against the selected local input: {len(payload['edits'])} edit ranges\n"
            f"- Original SHA-256: {payload['source_sha256']}\n"
            f"- Output SHA-256: {payload['output_sha256']}\n"
            f"- Payload SHA-256: {patch.digest(preview.raw)}\n"
            "- Attribution and permission to share: TODO\n"
            "- Device, Android version, driver and app build: Not tested\n"
            "- Stock vs. patched scene, settings, FPS, pacing and speed: Not tested\n"
            "- Audio and save/reload: Not tested\n"
        ).encode("utf-8"),
        out / "PULL_REQUEST.md": (
            f"## {d.game}: {d.name}\n\n{d.description}\n\n"
            f"**Target:** {d.region}, {d.title_id}, {d.version} / {d.app_version}.\n\n"
            "**Evidence:** Exact source and reconstructed output verified locally. Gameplay not tested by the wizard.\n\n"
            f"1. Copy only the generated folder at `{d.catalog_folder}` into your Vita Native checkout.\n"
            "2. Finish its TESTING.md, disclose attribution, say what you tested, then remove the DRAFT line.\n"
            "3. Run `python tools/game_patch.py lint` and `python tools/game_patch.py catalog`.\n"
            "4. Open a source-only PR and use this text as a starter. Keep the portable bundle for sharing with testers.\n\n"
            "Do not submit original or edited game files, firmware, licenses, saves, or private paths. "
            "Do not mark a device verified from this report alone.\n"
        ).encode("utf-8"),
    }
    for path, data in files.items():
        with path.open("xb") as dest:
            dest.write(data)
    return out


class Wizard:
    def __init__(self, root):
        import tkinter as tk
        from tkinter import filedialog, messagebox, ttk
        self.root, self.dialog, self.messagebox = root, filedialog, messagebox
        self.preview = None
        self.pending = None
        self.executor = ThreadPoolExecutor(max_workers=1)
        self.fields = {}
        root.title("Vita Native Patch Wizard")
        root.minsize(750, 620)
        root.protocol("WM_DELETE_WINDOW", self.close)
        panel = ttk.Frame(root, padding=14)
        panel.pack(expand=True, fill="both")
        panel.columnconfigure(1, weight=1)
        panel.columnconfigure(3, weight=1)
        panel.rowconfigure(10, weight=1)

        ttk.Label(panel, text="1. Pick the original and edited ARM ELF files").grid(
            row=0, column=0, columnspan=4, sticky="w", pady=(0, 4))
        for row, (key, name) in enumerate((("original", "Original"), ("edited", "Edited copy")), 1):
            var = self.fields[key] = tk.StringVar(root)
            ttk.Label(panel, text=name).grid(row=row, column=0, sticky="w")
            ttk.Entry(panel, textvariable=var).grid(row=row, column=1, columnspan=2, sticky="ew", padx=5, pady=2)
            ttk.Button(panel, text="Browse...", command=lambda k=key: self.pick(k)).grid(
                row=row, column=3, sticky="w")
        ttk.Label(panel, text="2. Identify the game and exact build").grid(
            row=3, column=0, columnspan=4, sticky="w", pady=(10, 3))
        entries = [
            ("game", "Game name", ""), ("game_slug", "Game ID (slug)", ""),
            ("name", "Patch name", ""), ("patch_id", "Patch ID (slug)", ""),
            ("region", "Region", ""), ("title_id", "Title ID", ""),
            ("version", "SFO version", ""), ("app_version", "SFO app version", ""),
            ("contributor", "GitHub username", ""), ("kind", "Patch type", "fix"),
        ]
        for index, (key, name, initial) in enumerate(entries):
            row, col = 4 + index // 2, 2 * (index % 2)
            var = self.fields[key] = tk.StringVar(root, value=initial)
            ttk.Label(panel, text=name).grid(row=row, column=col, sticky="w")
            widget = (ttk.Combobox(panel, textvariable=var, values=sorted(catalog.KINDS), state="readonly")
                      if key == "kind" else ttk.Entry(panel, textvariable=var))
            widget.grid(row=row, column=col+1, sticky="ew", padx=5, pady=2)
        var = self.fields["description"] = tk.StringVar(root)
        ttk.Label(panel, text="What it changes").grid(row=9, column=0, sticky="w")
        ttk.Entry(panel, textvariable=var).grid(row=9, column=1, columnspan=3, sticky="ew", padx=5, pady=4)
        preview_panel = ttk.Frame(panel)
        preview_panel.grid(row=10, column=0, columnspan=4, sticky="nsew", pady=6)
        preview_panel.columnconfigure(0, weight=1)
        preview_panel.rowconfigure(0, weight=1)
        self.output = tk.Text(preview_panel, wrap="word", height=9, width=60, state="disabled")
        self.output.grid(row=0, column=0, sticky="nsew")
        scroll = ttk.Scrollbar(preview_panel, command=self.output.yview)
        scroll.grid(row=0, column=1, sticky="ns")
        self.output.configure(yscrollcommand=scroll.set)
        self.status = tk.StringVar(root, value="3. Preview the changes, then export to a new local folder.")
        ttk.Label(panel, textvariable=self.status, wraplength=520).grid(
            row=11, column=0, columnspan=3, sticky="w")
        buttons = ttk.Frame(panel)
        buttons.grid(row=11, column=3, sticky="e")
        self.check_button = ttk.Button(buttons, text="Preview", command=self.check)
        self.check_button.pack(side="left", padx=4)
        self.export_button = ttk.Button(buttons, text="Export...", command=self.export, state="disabled")
        self.export_button.pack(side="left")
        for value in self.fields.values():
            value.trace_add("write", self.invalidate)
        self.revision = 0

    def pick(self, key):
        chosen = self.dialog.askopenfilename(parent=self.root, title="Select local ARM ELF",
                                             filetypes=[("ELF or BIN", "*.elf *.bin"), ("All files", "*")])
        if chosen:
            self.fields[key].set(chosen)

    def show(self, text):
        self.output.configure(state="normal")
        self.output.delete("1.0", "end")
        self.output.insert("1.0", text)
        self.output.configure(state="disabled")

    def invalidate(self, *_args):
        self.revision += 1
        self.preview = None
        self.export_button.configure(state="disabled")
        self.show("")
        self.status.set("Preview the current inputs before exporting.")

    def check(self):
        if self.pending is not None:
            return
        values = {k: v.get().strip() for k, v in self.fields.items()}
        original, edited = Path(values.pop("original")), Path(values.pop("edited"))
        self.checked_revision = self.revision
        self.preview = None
        self.export_button.configure(state="disabled")
        self.check_button.configure(state="disabled")
        self.status.set("Comparing files and verifying the patch...")
        self.pending = self.executor.submit(create_preview, Details(**values), original, edited)
        self.root.after(40, self.poll)

    def poll(self):
        if not self.pending.done():
            self.root.after(40, self.poll)
            return
        future, self.pending = self.pending, None
        self.check_button.configure(state="normal")
        if self.revision != self.checked_revision:
            self.status.set("Inputs changed. Preview again before exporting.")
            return
        try:
            self.preview = future.result()
            self.show(self.preview.text())
            self.status.set("Byte checks passed. Export the patch files and draft report.")
            self.export_button.configure(state="normal")
        except (OSError, ValueError, RecursionError) as error:
            self.show("")
            self.status.set("Could not verify the patch. Check the inputs and try again.")
            self.messagebox.showerror("Patch preview", str(error), parent=self.root)

    def export(self):
        if self.preview is None:
            return
        parent = self.dialog.askdirectory(parent=self.root, title="Choose a parent folder for the export")
        if not parent:
            return
        try:
            path = export_preview(self.preview, Path(parent))
            self.status.set("Exported. Finish TESTING.md before opening a PR.")
            self.messagebox.showinfo("Patch files exported",
                                     f"Saved to:\n{path}\n\nNothing was uploaded.", parent=self.root)
        except FileExistsError:
            self.messagebox.showerror("Export not overwritten",
                                      "That submission folder already exists. Choose a different parent folder.",
                                      parent=self.root)
        except (OSError, ValueError) as error:
            self.messagebox.showerror("Export failed", str(error), parent=self.root)

    def close(self):
        self.executor.shutdown(wait=False, cancel_futures=True)
        self.root.destroy()


def main():
    try:
        import tkinter as tk
    except ImportError:
        raise SystemExit("The wizard needs Python 3.11+ with Tkinter. The CLI still works without it.")
    try:
        root = tk.Tk()
    except tk.TclError:
        raise SystemExit("The wizard needs a graphical desktop. Use tools/game_patch.py on a headless system.")
    Wizard(root)
    root.mainloop()


if __name__ == "__main__":
    main()
