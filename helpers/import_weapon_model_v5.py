import json
import re
import shutil
import tempfile
import zipfile
from pathlib import Path
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

DEFAULT_PACK_DIR = Path(__file__).resolve().parent.parent / "LegendsAndLifestealPack"


def find_assets_root(file_path: Path) -> Path | None:
    """Walk up from a selected .json or .png file to find the enclosing 'assets' directory."""
    for parent in file_path.parents:
        if parent.name == "assets":
            return parent
    return None


def get_existing_item_ids(dest_pack: Path) -> list[str]:
    """Return item IDs from the destination pack's item definitions."""
    items_dir = dest_pack / "assets" / "legendary" / "items"
    return sorted(path.relative_to(items_dir).with_suffix("").as_posix()
                  for path in items_dir.rglob("*.json") if path.is_file())


def rebuild_pack_zip(dest_pack: Path) -> Path:
    zip_out = dest_pack.parent / f"{dest_pack.name}.zip"
    with tempfile.NamedTemporaryFile(prefix=".resource-pack-", suffix=".tmp",
                                     dir=dest_pack.parent, delete=False) as temporary:
        temporary_path = Path(temporary.name)
    try:
        with zipfile.ZipFile(temporary_path, "w", zipfile.ZIP_DEFLATED) as archive:
            for path in sorted(dest_pack.rglob("*")):
                if path.is_symlink():
                    raise ValueError(f"Resource pack contains a symbolic link: {path}")
                if path.is_file():
                    archive.write(path, path.relative_to(dest_pack).as_posix())
        temporary_path.replace(zip_out)
    finally:
        temporary_path.unlink(missing_ok=True)
    return zip_out


def copy_texture(source: Path, destination: Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    if source.resolve() != destination.resolve():
        shutil.copy2(source, destination)
    source_metadata = source.with_name(f"{source.name}.mcmeta")
    destination_metadata = destination.with_name(f"{destination.name}.mcmeta")
    if source_metadata.is_file() and source_metadata.resolve() != destination_metadata.resolve():
        shutil.copy2(source_metadata, destination_metadata)


def import_standalone_texture(dest_pack: Path, item_id: str, source: Path) -> list[str]:
    relative_id = Path(*item_id.split("/"))
    items = dest_pack / "assets" / "legendary" / "items"
    models = dest_pack / "assets" / "legendary" / "models"
    texture = dest_pack / "assets" / "legendary" / "textures" / "item" / f"{relative_id}.png"
    item_path = items / f"{relative_id}.json"
    model_id = f"item/{item_id}"
    if item_path.is_file():
        item_data = json.loads(item_path.read_text(encoding="utf-8"))
        if not isinstance(item_data, dict):
            raise ValueError(f"Item definition must contain an object: {item_path}")
        item_model = item_data.get("model", {})
        if not isinstance(item_model, dict) or item_model.get("type") != "minecraft:model":
            raise ValueError(f"{item_path.name} has a complex item definition; select a model JSON instead.")
        model_reference = item_model.get("model")
        if not isinstance(model_reference, str) or not model_reference.startswith("legendary:item/"):
            raise ValueError(f"{item_path.name} must reference a legendary:item model.")
        model_id = model_reference.removeprefix("legendary:")
        if any(part in ("", ".", "..") for part in model_id.split("/")) or not re.fullmatch(r"[a-z0-9._/-]+", model_id):
            raise ValueError(f"Invalid model reference in {item_path.name}: {model_reference}")
    model_path = models / f"{Path(*model_id.split('/'))}.json"
    if model_path.is_file():
        model = json.loads(model_path.read_text(encoding="utf-8"))
        if not isinstance(model, dict):
            raise ValueError(f"Model JSON must contain an object: {model_path}")
        textures = model.get("textures", {})
        if not isinstance(textures, dict):
            raise ValueError(f"Invalid textures in {model_path.name}.")
        primary = next((key for key, value in textures.items() if value == f"legendary:item/{item_id}"), None)
        if primary is None:
            primary = next((key for key, value in textures.items()
                            if key != "particle" and isinstance(value, str) and not value.startswith("#")), None)
        if primary is None:
            if model.get("parent") not in ("item/generated", "minecraft:item/generated"):
                raise ValueError(f"No editable texture found in {model_path.name}; select a model JSON instead.")
            primary = "layer0"
        textures[primary] = f"legendary:item/{item_id}"
        model["textures"] = textures
    else:
        model = {"parent": "item/generated", "textures": {"layer0": f"legendary:item/{item_id}"}}

    copy_texture(source, texture)
    model_path.parent.mkdir(parents=True, exist_ok=True)
    model_path.write_text(json.dumps(model, indent=2), encoding="utf-8")
    if not item_path.exists():
        item_path.parent.mkdir(parents=True, exist_ok=True)
        item_path.write_text(json.dumps({"model": {"type": "minecraft:model", "model": f"legendary:item/{item_id}"}},
                                        indent=2), encoding="utf-8")
    return [f"{item_id}.png"]


class WeaponImporterApp:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Legendary Items — Resource Pack Importer")
        self.root.geometry("580x460")
        self.root.resizable(False, False)
        self.root.configure(bg="#18181b")

        # Center window on screen
        self.root.update_idletasks()
        x = (self.root.winfo_screenwidth() // 2) - 290
        y = (self.root.winfo_screenheight() // 2) - 230
        self.root.geometry(f"580x460+{x}+{y}")

        self.dest_pack = DEFAULT_PACK_DIR
        self.src_model: Path | None = None
        self.src_png: Path | None = None
        self.assets_root: Path | None = None

        self._setup_styles()
        self._build_ui()

    def _setup_styles(self):
        style = ttk.Style()
        style.theme_use("clam")

        bg_dark = "#18181b"
        bg_card = "#27272a"
        fg_text = "#f4f4f5"
        fg_muted = "#a1a1aa"
        accent = "#10b981"
        accent_hover = "#059669"

        style.configure("TFrame", background=bg_dark)
        style.configure("Card.TFrame", background=bg_card)
        style.configure("TLabel", background=bg_dark, foreground=fg_text, font=("Segoe UI", 10))
        style.configure("Header.TLabel", background=bg_dark, foreground="#ffffff", font=("Segoe UI", 14, "bold"))
        style.configure("Sub.TLabel", background=bg_dark, foreground=fg_muted, font=("Segoe UI", 9))
        style.configure("CardTitle.TLabel", background=bg_card, foreground="#ffffff", font=("Segoe UI", 10, "bold"))
        style.configure("CardText.TLabel", background=bg_card, foreground="#d4d4d8", font=("Segoe UI", 9))
        style.configure("Match.TLabel", background=bg_card, foreground="#34d399", font=("Segoe UI", 9, "bold"))

        style.configure(
            "Secondary.TButton",
            background="#3f3f46",
            foreground="#ffffff",
            font=("Segoe UI", 9, "bold"),
            borderwidth=0,
            padding=(12, 6),
        )
        style.map("Secondary.TButton", background=[("active", "#52525b")])

        style.configure(
            "Primary.TButton",
            background=accent,
            foreground="#09090b",
            font=("Segoe UI", 10, "bold"),
            borderwidth=0,
            padding=(16, 10),
        )
        style.map("Primary.TButton", background=[("active", accent_hover)])

        style.configure(
            "TCombobox",
            fieldbackground="#3f3f46",
            background="#3f3f46",
            foreground="#ffffff",
            arrowcolor="#ffffff",
            padding=5,
        )

    def _build_ui(self):
        container = ttk.Frame(self.root, padding=20)
        container.pack(fill="both", expand=True)

        # Header
        ttk.Label(container, text="Legendary Items Model Importer", style="Header.TLabel").pack(anchor="w")
        ttk.Label(
            container,
            text="Pick an extracted model or a PNG texture to import and rebuild the pack.",
            style="Sub.TLabel",
        ).pack(anchor="w", pady=(2, 14))

        # Step 1: Destination Pack Folder
        card1 = ttk.Frame(container, style="Card.TFrame", padding=12)
        card1.pack(fill="x", pady=(0, 10))

        row1 = ttk.Frame(card1, style="Card.TFrame")
        row1.pack(fill="x")
        ttk.Label(row1, text="1. Destination Pack Folder", style="CardTitle.TLabel").pack(side="left")
        ttk.Button(row1, text="Change Folder...", style="Secondary.TButton", command=self._change_dest_pack).pack(
            side="right"
        )

        self.dest_var = tk.StringVar(value=str(self.dest_pack))
        ttk.Label(card1, textvariable=self.dest_var, style="CardText.TLabel", wraplength=510).pack(
            anchor="w", pady=(4, 0)
        )

        # Step 2: Source Model / Texture Picker
        card2 = ttk.Frame(container, style="Card.TFrame", padding=12)
        card2.pack(fill="x", pady=(0, 10))

        row2 = ttk.Frame(card2, style="Card.TFrame")
        row2.pack(fill="x")
        ttk.Label(row2, text="2. Source Item File (.json or .png)", style="CardTitle.TLabel").pack(side="left")
        ttk.Button(row2, text="Browse File...", style="Secondary.TButton", command=self._pick_source_file).pack(
            side="right"
        )

        self.pair_status_var = tk.StringVar(value="No file selected yet.")
        self.pair_label = ttk.Label(card2, textvariable=self.pair_status_var, style="CardText.TLabel", wraplength=510)
        self.pair_label.pack(anchor="w", pady=(6, 0))

        # Step 3: Target item ID
        card3 = ttk.Frame(container, style="Card.TFrame", padding=12)
        card3.pack(fill="x", pady=(0, 16))

        ttk.Label(
            card3,
            text="3. Target Item ID (from assets/legendary/items/*.json)",
            style="CardTitle.TLabel",
        ).pack(anchor="w", pady=(0, 6))

        options = get_existing_item_ids(self.dest_pack)
        self.weapon_var = tk.StringVar(value=options[0] if options else "")
        self.weapon_combo = ttk.Combobox(card3, textvariable=self.weapon_var, values=options, font=("Segoe UI", 10))
        self.weapon_combo.pack(fill="x")

        # Bottom Action Button
        ttk.Button(
            container,
            text="Import & Rebuild Resource Pack ZIP",
            style="Primary.TButton",
            command=self._run_import,
        ).pack(fill="x")

    def _change_dest_pack(self):
        chosen = filedialog.askdirectory(title="Select Your Resource Pack Folder")
        if chosen:
            self.dest_pack = Path(chosen)
            self.dest_var.set(str(self.dest_pack))
            options = get_existing_item_ids(self.dest_pack)
            self.weapon_combo["values"] = options
            self.weapon_var.set(options[0] if options else "")

    def _pick_source_file(self):
        picked_file = filedialog.askopenfilename(
            title="Select Either the Model (.json) OR Texture (.png) File",
            filetypes=[
                ("Model JSON or Texture PNG", "*.json *.png"),
                ("Model JSON", "*.json"),
                ("Texture PNG", "*.png"),
            ],
        )
        if not picked_file:
            return

        picked_path = Path(picked_file)
        assets_root = find_assets_root(picked_path)
        if not assets_root:
            if picked_path.suffix.lower() == ".png":
                self.assets_root = None
                self.src_model = None
                self.src_png = picked_path
                self.pair_status_var.set(f"Texture: {picked_path.name} (using the target item model)")
                self.pair_label.configure(style="Match.TLabel")
                return
            messagebox.showerror(
                "Invalid Folder",
                "Could not find an 'assets' folder above the selected file.\n"
                "Extract the source resource pack first and select a file inside its assets/ directory.",
            )
            return

        rel_to_assets = picked_path.relative_to(assets_root)
        if len(rel_to_assets.parts) < 2:
            messagebox.showerror("Invalid Structure", "Selected file is not inside a valid namespace folder.")
            return

        src_namespace = rel_to_assets.parts[0]
        if picked_path.suffix.lower() == ".json" and rel_to_assets.parts[1] == "items":
            try:
                definition = json.loads(picked_path.read_text(encoding="utf-8"))
                item_model = definition.get("model") if isinstance(definition, dict) else None
                if not isinstance(item_model, dict) or item_model.get("type") != "minecraft:model":
                    raise ValueError("This item definition is not a simple model; select its model JSON instead.")
                reference = item_model.get("model")
                if not isinstance(reference, str):
                    raise ValueError("The item definition has no model reference.")
                if ":" in reference:
                    src_namespace, model_name = reference.split(":", 1)
                else:
                    src_namespace, model_name = "minecraft", reference
                if (not re.fullmatch(r"[a-z0-9._-]+", src_namespace)
                        or not re.fullmatch(r"[a-z0-9._/-]+", model_name)
                        or any(part in ("", ".", "..") for part in model_name.split("/"))):
                    raise ValueError(f"Invalid model reference: {reference}")
                picked_path = assets_root / src_namespace / "models" / f"{Path(*model_name.split('/'))}.json"
                if not picked_path.is_file():
                    raise ValueError(f"The referenced model was not found: {picked_path}")
            except (OSError, UnicodeError, ValueError) as error:
                messagebox.showerror("Invalid Item Definition", str(error))
                return
        stem_name = picked_path.stem

        src_model = None
        src_png = None

        if picked_path.suffix.lower() == ".json":
            src_model = picked_path
            candidate_png = assets_root / src_namespace / "textures" / "item" / f"{stem_name}.png"
            if not candidate_png.exists():
                tex_dir = assets_root / src_namespace / "textures"
                if tex_dir.exists():
                    matches = list(tex_dir.rglob(f"{stem_name}.png"))
                    candidate_png = matches[0] if matches else None
            src_png = candidate_png
        else:
            src_png = picked_path
            candidate_model = assets_root / src_namespace / "models" / "item" / f"{stem_name}.json"
            if not candidate_model.exists():
                mod_dir = assets_root / src_namespace / "models"
                if mod_dir.exists():
                    matches = list(mod_dir.rglob(f"{stem_name}.json"))
                    if not matches:
                        for mj in mod_dir.rglob("*.json"):
                            try:
                                if stem_name in mj.read_text(encoding="utf-8"):
                                    matches.append(mj)
                                    break
                            except (OSError, UnicodeError) as error:
                                messagebox.showerror("Cannot Read Model", f"Could not read {mj}:\n{error}")
                                return
                    candidate_model = matches[0] if matches else None
            src_model = candidate_model

        if (not src_model or not src_model.exists()) and src_png and src_png.exists():
            self.assets_root = None
            self.src_model = None
            self.src_png = src_png
            self.pair_status_var.set(f"Texture: {src_png.name} (using the target item model)")
            self.pair_label.configure(style="Match.TLabel")
            return

        if not src_model or not src_model.exists():
            messagebox.showerror(
                "Missing Model JSON",
                f"Found '{picked_path.name}', but could not locate a matching model .json inside:\n"
                f"{assets_root / src_namespace / 'models'}",
            )
            return

        self.assets_root = assets_root
        self.src_model = src_model
        self.src_png = src_png

        png_label = src_png.name if (src_png and src_png.exists()) else "(referenced inside JSON)"
        self.pair_status_var.set(f"Model: {src_model.name}   |   Texture: {png_label}")
        self.pair_label.configure(style="Match.TLabel")

    def _run_import(self):
        try:
            self._run_import_checked()
        except (OSError, UnicodeError, ValueError) as error:
            messagebox.showerror("Import Failed", str(error))

    def _run_import_checked(self):
        if not self.src_model and not self.src_png:
            messagebox.showwarning("No File Selected", "Please select a source .json or .png file first.")
            return

        weapon_id = self.weapon_var.get().strip().lower().replace(" ", "_")
        if (not re.fullmatch(r"[a-z0-9._/-]+", weapon_id)
                or any(part in ("", ".", "..") for part in weapon_id.split("/"))):
            messagebox.showwarning("Invalid Item ID", "Choose an item ID containing only lowercase letters, digits, _, -, ., or /.")
            return
        if not self.dest_pack.is_dir():
            raise ValueError(f"Destination resource pack folder does not exist: {self.dest_pack}")
        if self.src_png and not self.src_png.is_file():
            raise ValueError(f"Source texture does not exist: {self.src_png}")

        if not self.src_model:
            copied_textures = import_standalone_texture(self.dest_pack, weapon_id, self.src_png)
            created_metadata = self._ensure_pack_metadata()
            zip_out = rebuild_pack_zip(self.dest_pack)
            self.weapon_combo["values"] = get_existing_item_ids(self.dest_pack)
            metadata_note = "\nCreated a default pack.mcmeta." if created_metadata else ""
            messagebox.showinfo("Import Complete!", f"Imported '{weapon_id}': {', '.join(copied_textures)}\n\n"
                                f"Resource pack ZIP: {zip_out}{metadata_note}")
            return

        dest_tex_dir = self.dest_pack / "assets" / "legendary" / "textures" / "item"
        dest_mod_dir = self.dest_pack / "assets" / "legendary" / "models" / "item"
        dest_itm_dir = self.dest_pack / "assets" / "legendary" / "items"
        dest_tex_dir.mkdir(parents=True, exist_ok=True)
        dest_mod_dir.mkdir(parents=True, exist_ok=True)
        dest_itm_dir.mkdir(parents=True, exist_ok=True)

        with open(self.src_model, "r", encoding="utf-8") as f:
            model_data = json.load(f)
        if not isinstance(model_data, dict):
            raise ValueError(f"Model JSON must contain an object: {self.src_model}")
        if not self.assets_root:
            raise ValueError("A model JSON must be inside an extracted resource pack's assets folder.")

        textures = model_data.get("textures", {})
        if not isinstance(textures, dict):
            raise ValueError(f"Model textures must be an object: {self.src_model}")
        copied_textures = []
        updated_textures = {}
        copies = []
        tex_counter = 0
        references = {value for value in textures.values()
                      if isinstance(value, str) and not value.startswith("#")}

        for key, tex_ref in textures.items():
            if not isinstance(tex_ref, str):
                raise ValueError(f"Invalid texture reference in {self.src_model.name}: {key}")
            if tex_ref.startswith("#"):
                updated_textures[key] = tex_ref
                continue

            if ":" in tex_ref:
                ns, rel_tex = tex_ref.split(":", 1)
            else:
                ns, rel_tex = "minecraft", tex_ref

            if (not re.fullmatch(r"[a-z0-9._-]+", ns)
                    or not re.fullmatch(r"[a-z0-9._/-]+", rel_tex)
                    or any(part in ("", ".", "..") for part in rel_tex.split("/"))):
                raise ValueError(f"Invalid texture reference in {self.src_model.name}: {tex_ref}")
            ref_png = self.assets_root / ns / "textures" / f"{rel_tex}.png"

            if not ref_png.exists() and len(references) == 1 and self.src_png and self.src_png.exists():
                ref_png = self.src_png

            if ref_png.is_file():
                suffix = "" if tex_counter == 0 else f"_{tex_counter}"
                new_tex_name = f"{weapon_id}{suffix}"
                copies.append((ref_png, dest_tex_dir / f"{Path(*new_tex_name.split('/'))}.png"))
                updated_textures[key] = f"legendary:item/{new_tex_name}"
                if f"{new_tex_name}.png" not in copied_textures:
                    copied_textures.append(f"{new_tex_name}.png")
                tex_counter += 1
            elif ns == "minecraft":
                updated_textures[key] = tex_ref
            else:
                raise ValueError(f"Texture not found for {self.src_model.name}: {tex_ref}")

        if not textures and self.src_png and self.src_png.exists():
            copies.append((self.src_png, dest_tex_dir / f"{Path(*weapon_id.split('/'))}.png"))
            updated_textures["layer0"] = f"legendary:item/{weapon_id}"
            copied_textures.append(f"{weapon_id}.png")

        with tempfile.TemporaryDirectory(prefix="legendary-import-") as temporary:
            staged = []
            for index, (source, destination) in enumerate(copies):
                staged_source = Path(temporary) / f"{index}.png"
                copy_texture(source, staged_source)
                staged.append((staged_source, destination))
            for source, destination in staged:
                copy_texture(source, destination)

        if updated_textures:
            model_data["textures"] = updated_textures

        model_path = dest_mod_dir / f"{Path(*weapon_id.split('/'))}.json"
        model_path.parent.mkdir(parents=True, exist_ok=True)
        with open(model_path, "w", encoding="utf-8") as f:
            json.dump(model_data, f, indent=2)

        client_item_data = {
            "model": {
                "type": "minecraft:model",
                "model": f"legendary:item/{weapon_id}",
            }
        }
        item_path = dest_itm_dir / f"{Path(*weapon_id.split('/'))}.json"
        item_path.parent.mkdir(parents=True, exist_ok=True)
        with open(item_path, "w", encoding="utf-8") as f:
            json.dump(client_item_data, f, indent=2)

        created_metadata = self._ensure_pack_metadata()
        zip_out = rebuild_pack_zip(self.dest_pack)

        self.weapon_combo["values"] = get_existing_item_ids(self.dest_pack)

        metadata_note = "\nCreated a default pack.mcmeta." if created_metadata else ""
        messagebox.showinfo(
            "Import Complete!",
            f"Successfully imported '{weapon_id}'!\n\n"
            f"• Model: assets/legendary/models/item/{weapon_id}.json\n"
            f"• Client Item: assets/legendary/items/{weapon_id}.json\n"
            f"• Textures copied: {', '.join(copied_textures) if copied_textures else 'None'}\n"
            f"• Clean ZIP built at:\n{zip_out}{metadata_note}",
        )

    def _ensure_pack_metadata(self) -> bool:
        mcmeta_path = self.dest_pack / "pack.mcmeta"
        if not mcmeta_path.exists():
            mcmeta_data = {
                "pack": {
                    "pack_format": 88,
                    "supported_formats": [46, 99],
                    "description": "Legendary Weapons (com.l413)",
                }
            }
            with open(mcmeta_path, "w", encoding="utf-8") as f:
                json.dump(mcmeta_data, f, indent=2)
            return True
        metadata = json.loads(mcmeta_path.read_text(encoding="utf-8"))
        if not isinstance(metadata, dict) or not isinstance(metadata.get("pack"), dict):
            raise ValueError(f"Invalid resource pack metadata: {mcmeta_path}")
        return False


if __name__ == "__main__":
    root = tk.Tk()
    app = WeaponImporterApp(root)
    root.mainloop()
