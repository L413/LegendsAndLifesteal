import importlib.util
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("resource_pack_importer", ROOT / "helpers" / "import_weapon_model_v5.py")
assert SPEC is not None and SPEC.loader is not None
importer = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(importer)


class ResourcePackImporterTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.pack = self.root / "pack"
        self.items = self.pack / "assets" / "legendary" / "items"
        self.models = self.pack / "assets" / "legendary" / "models" / "item"
        self.textures = self.pack / "assets" / "legendary" / "textures" / "item"
        for directory in (self.items, self.models, self.textures):
            directory.mkdir(parents=True)
        (self.pack / "pack.mcmeta").write_text('{"pack":{"pack_format":88}}', encoding="utf-8")
        (self.pack / "pack.png").write_bytes(b"pack icon")

    def app(self, item_id):
        app = importer.WeaponImporterApp.__new__(importer.WeaponImporterApp)
        app.dest_pack = self.pack
        app.weapon_var = Mock()
        app.weapon_var.get.return_value = item_id
        app.weapon_combo = {}
        app.pair_status_var = Mock()
        app.pair_label = Mock()
        app.src_model = None
        app.src_png = None
        app.assets_root = None
        return app

    def test_default_and_discovery_use_actual_item_definitions(self):
        self.assertEqual(ROOT / "LegendsAndLifestealPack", importer.DEFAULT_PACK_DIR)
        self.assertTrue({"wardens_heart", "miners_core", "alchemists_flask", "breeze_totem",
                         "stash_chest", "breach_key"}.issubset(importer.get_existing_item_ids(importer.DEFAULT_PACK_DIR)))
        self.assertEqual([], importer.get_existing_item_ids(self.pack))
        (self.items / "miners_core.json").write_text("{}", encoding="utf-8")
        (self.items / "breach_key.json").write_text("{}", encoding="utf-8")
        nested = self.items / "relics"
        nested.mkdir()
        (nested / "example.json").write_text("{}", encoding="utf-8")
        self.assertEqual(["breach_key", "miners_core", "relics/example"], importer.get_existing_item_ids(self.pack))

    def test_standalone_png_updates_selected_item_and_preserves_pack_files(self):
        item_id = "miners_core"
        definition = {"model": {"type": "minecraft:model", "model": f"legendary:item/{item_id}"}}
        model = {"parent": "item/generated", "textures": {"layer0": f"legendary:item/{item_id}"}}
        (self.items / f"{item_id}.json").write_text(json.dumps(definition), encoding="utf-8")
        (self.models / f"{item_id}.json").write_text(json.dumps(model), encoding="utf-8")
        source = self.root / "new_texture.png"
        source.write_bytes(b"standalone texture")
        app = self.app(item_id)
        with patch.object(importer.filedialog, "askopenfilename", return_value=str(source)), \
                patch.object(importer.messagebox, "showerror") as error, \
                patch.object(importer.messagebox, "showwarning") as warning, \
                patch.object(importer.messagebox, "showinfo") as success:
            app._pick_source_file()
            app._run_import()
        error.assert_not_called()
        warning.assert_not_called()
        success.assert_called_once()
        self.assertEqual(b"standalone texture", (self.textures / f"{item_id}.png").read_bytes())
        self.assertEqual(model, json.loads((self.models / f"{item_id}.json").read_text(encoding="utf-8")))
        with zipfile.ZipFile(self.root / "pack.zip") as archive:
            self.assertEqual(b"pack icon", archive.read("pack.png"))
            self.assertEqual(b"standalone texture", archive.read(f"assets/legendary/textures/item/{item_id}.png"))

    def test_invalid_item_id_cannot_write_outside_pack(self):
        app = self.app("../outside")
        app.src_png = self.root / "texture.png"
        app.src_png.write_bytes(b"texture")
        with patch.object(importer.messagebox, "showerror") as error, \
                patch.object(importer.messagebox, "showwarning") as warning:
            app._run_import()
        self.assertTrue(error.called or warning.called)
        self.assertFalse((self.root / "outside.png").exists())
        self.assertFalse((self.root / "pack.zip").exists())

    def test_imports_item_definition_and_its_referenced_model(self):
        source_assets = self.root / "source" / "assets"
        item_dir = source_assets / "custom" / "items"
        model_dir = source_assets / "custom" / "models" / "item"
        texture_dir = source_assets / "custom" / "textures" / "item"
        for directory in (item_dir, model_dir, texture_dir):
            directory.mkdir(parents=True)
        item_file = item_dir / "different_name.json"
        item_file.write_text(json.dumps({"model": {"type": "minecraft:model", "model": "custom:item/source"}}),
                             encoding="utf-8")
        (model_dir / "source.json").write_text(json.dumps({
            "parent": "item/generated", "textures": {"layer0": "custom:item/source"}
        }), encoding="utf-8")
        (texture_dir / "source.png").write_bytes(b"source texture")
        (texture_dir / "source.png.mcmeta").write_text('{"animation":{}}', encoding="utf-8")
        app = self.app("relics/example")
        with patch.object(importer.filedialog, "askopenfilename", return_value=str(item_file)), \
                patch.object(importer.messagebox, "showerror") as error, \
                patch.object(importer.messagebox, "showwarning") as warning, \
                patch.object(importer.messagebox, "showinfo") as success:
            app._pick_source_file()
            app._run_import()
        error.assert_not_called()
        warning.assert_not_called()
        success.assert_called_once()
        self.assertEqual(b"source texture", (self.textures / "relics" / "example.png").read_bytes())
        self.assertTrue((self.textures / "relics" / "example.png.mcmeta").is_file())
        model = json.loads((self.models / "relics" / "example.json").read_text(encoding="utf-8"))
        self.assertEqual("legendary:item/relics/example", model["textures"]["layer0"])
        self.assertIn("relics/example", importer.get_existing_item_ids(self.pack))

    def test_standalone_png_preserves_three_dimensional_model(self):
        model = {"elements": [{"name": "shape"}], "textures": {
            "0": "legendary:item/mjolnir", "particle": "legendary:item/mjolnir_1"
        }}
        (self.items / "mjolnir.json").write_text(
            '{"model":{"type":"minecraft:model","model":"legendary:item/mjolnir"}}', encoding="utf-8"
        )
        (self.models / "mjolnir.json").write_text(json.dumps(model), encoding="utf-8")
        source = self.root / "texture.png"
        source.write_bytes(b"texture")
        importer.import_standalone_texture(self.pack, "mjolnir", source)
        self.assertEqual(model, json.loads((self.models / "mjolnir.json").read_text(encoding="utf-8")))
        self.assertEqual(b"texture", (self.textures / "mjolnir.png").read_bytes())

    def test_missing_model_texture_does_not_replace_existing_archive(self):
        source_assets = self.root / "source" / "assets"
        model_dir = source_assets / "custom" / "models" / "item"
        texture_dir = source_assets / "custom" / "textures" / "item"
        model_dir.mkdir(parents=True)
        texture_dir.mkdir(parents=True)
        model_file = model_dir / "source.json"
        model_file.write_text(json.dumps({
            "textures": {"0": "custom:item/present", "1": "custom:item/missing"}
        }), encoding="utf-8")
        (texture_dir / "present.png").write_bytes(b"present")
        existing_zip = self.root / "pack.zip"
        existing_zip.write_bytes(b"original archive")
        app = self.app("breach_key")
        app.src_model = model_file
        app.assets_root = source_assets
        with patch.object(importer.messagebox, "showerror") as error, \
                patch.object(importer.messagebox, "showinfo") as success:
            app._run_import()
        error.assert_called_once()
        success.assert_not_called()
        self.assertFalse((self.textures / "breach_key.png").exists())
        self.assertEqual(b"original archive", existing_zip.read_bytes())

    def test_import_from_destination_pack_does_not_overwrite_source_textures(self):
        source_model = self.models / "mjolnir.json"
        source_model.write_text(json.dumps({"textures": {
            "0": "legendary:item/mjolnir_1", "1": "legendary:item/mjolnir"
        }}), encoding="utf-8")
        (self.textures / "mjolnir.png").write_bytes(b"first")
        (self.textures / "mjolnir_1.png").write_bytes(b"second")
        app = self.app("mjolnir")
        app.src_model = source_model
        app.assets_root = self.pack / "assets"
        with patch.object(importer.messagebox, "showerror") as error, \
                patch.object(importer.messagebox, "showinfo") as success:
            app._run_import()
        error.assert_not_called()
        success.assert_called_once()
        self.assertEqual(b"second", (self.textures / "mjolnir.png").read_bytes())
        self.assertEqual(b"first", (self.textures / "mjolnir_1.png").read_bytes())


if __name__ == "__main__":
    unittest.main()
