#!/usr/bin/env python3
"""Desktop picker for composing selected Vita Native cheats from multiple files."""
from pathlib import Path
import sys

if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from tools import patch_pack as packs


class Picker:
    def __init__(self, root):
        import tkinter as tk
        from tkinter import filedialog, messagebox, ttk
        self.root, self.files, self.dialog = root, (), filedialog
        self.messagebox = messagebox
        self.choices = {}
        root.title("Vita Native Patch Picker")
        root.minsize(620, 420)
        panel = ttk.Frame(root, padding=14)
        panel.pack(fill="both", expand=True)
        panel.columnconfigure(1, weight=1)
        panel.rowconfigure(3, weight=1)
        self.original = tk.StringVar(root)
        ttk.Label(panel, text="Stock executable").grid(row=0, column=0, sticky="w")
        ttk.Entry(panel, textvariable=self.original).grid(row=0, column=1, sticky="ew", padx=6)
        ttk.Button(panel, text="Browse...", command=self.pick_original).grid(row=0, column=2)
        ttk.Button(panel, text="Add patch files...", command=self.add).grid(row=1, column=0, pady=8)
        ttk.Button(panel, text="Clear patch files", command=self.clear).grid(row=1, column=2)
        ttk.Label(panel, text="Tick only the entries you want. Imported entries start off.").grid(
            row=2, column=0, columnspan=3, sticky="w")
        self.tree = ttk.Treeview(panel, columns=("use", "name", "pack", "target"),
                                 show="headings", selectmode="browse")
        for key, title, width in (("use", "Enabled", 64), ("name", "Patch entry", 180),
                                  ("pack", "From pack", 125), ("target", "Game build", 180)):
            self.tree.heading(key, text=title)
            self.tree.column(key, width=width, stretch=(key != "use"))
        self.tree.grid(row=3, column=0, columnspan=2, sticky="nsew")
        scroll = ttk.Scrollbar(panel, command=self.tree.yview)
        scroll.grid(row=3, column=2, sticky="wns")
        self.tree.configure(yscrollcommand=scroll.set)
        self.tree.bind("<Double-1>", self.double_click)
        self.tree.bind("<space>", lambda _event: self.toggle())
        ttk.Button(panel, text="Toggle selected", command=self.toggle).grid(row=4, column=0, pady=8, sticky="w")
        self.status = tk.StringVar(root, value="Choose files to get started.")
        ttk.Label(panel, textvariable=self.status, wraplength=350).grid(row=4, column=1, sticky="w")
        ttk.Button(panel, text="Export build-input copy...", command=self.export).grid(row=4, column=2)
        self.enabled = set()

    def pick_original(self):
        value = self.dialog.askopenfilename(parent=self.root, title="Select the unmodified executable")
        if value:
            self.original.set(value)

    def add(self):
        files = self.dialog.askopenfilenames(parent=self.root, title="Select one or more patch packs",
                                             filetypes=[("Vita Native patches", "*.vnpack *.vnpatch")])
        if files:
            try:
                self.load([Path(p) for p in files])
            except (OSError, ValueError, RecursionError) as error:
                self.messagebox.showerror("Patch file not loaded", str(error), parent=self.root)

    def load(self, files):
        current = tuple(dict.fromkeys((*self.files, *files)))
        choices = packs.selections(current)
        for key, (name, entry) in choices.items():
            if not self.tree.exists(key):
                t = entry.target
                self.tree.insert("", "end", iid=key, values=("Off", entry.name, name,
                    f"{t['title_id']} {t['version']} / {t['app_version']}"))
        self.files, self.choices = current, choices
        self.status.set(f"{len(self.enabled)} enabled across {len(self.files)} input file(s).")

    def clear(self):
        self.tree.delete(*self.tree.get_children())
        self.files, self.choices = (), {}
        self.enabled.clear()
        self.status.set("No patch packs loaded.")

    def double_click(self, event):
        key = self.tree.identify_row(event.y)
        if key:
            self.tree.selection_set(key)
            self.toggle()

    def toggle(self):
        rows = self.tree.selection()
        if rows:
            key = rows[0]
            if key in self.enabled:
                self.enabled.remove(key)
            else:
                self.enabled.add(key)
            self.tree.set(key, "use", "On" if key in self.enabled else "Off")
            self.status.set(f"{len(self.enabled)} enabled across {len(self.files)} input file(s).")

    def export(self):
        if not self.enabled or not self.original.get():
            self.status.set("Choose the stock executable and at least one entry.")
            return
        output = self.dialog.asksaveasfilename(parent=self.root, title="Choose a new file for local testing",
                                              defaultextension=".elf", confirmoverwrite=False)
        if not output:
            return
        try:
            picked = [self.choices[k][1] for k in self.choices if k in self.enabled]
            packs.write_selection(Path(self.original.get()), Path(output), picked)
            self.status.set(f"Exported {len(picked)} selected patch(es). Original unchanged.")
        except (OSError, ValueError, RecursionError) as error:
            self.messagebox.showerror("Nothing applied to an existing file", str(error), parent=self.root)


def main():
    try:
        import tkinter as tk
    except ImportError:
        raise SystemExit("The picker needs Python with Tkinter, or use game_patch.py select.")
    try:
        root = tk.Tk()
    except tk.TclError:
        raise SystemExit("The picker needs a graphical desktop, or use game_patch.py select.")
    Picker(root)
    root.mainloop()


if __name__ == "__main__":
    main()
