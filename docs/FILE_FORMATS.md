# Data formats

Electromontazh associates each cabinet instance with a type, variant and revision. Enable **Menu → Application settings → Engineering mode**. With a cabinet open, choose **Menu → More**. You can also reach this screen through **Engineering tools → Cabinet data: imports, reports and backups**. Use **Data imports** for CSV tables. Review the preview, resolve errors against the source, then apply the table to the intended cabinet.

## Connection tables

Use a UTF-8 CSV with a header and one conductor per row. The importer accepts comma and semicolon separators. Quote fields containing a separator, quote or line break. The [training cabinet](../app/src/main/assets/types/TRAIN-D1_r1.cabinet.zip) contains a complete example.

| Columns | Meaning |
| --- | --- |
| `core`, `cable` | Provide a conductor or cable identifier |
| `from_device`, `to_device` | Provide at least one device column. `from_point` and `to_point` are equivalent. |
| `from_pin`, `to_pin`, `from_place`, `to_place` | Contact and mounting location at each end |
| `termination_from`, `termination_to`, `harness`, `cable_mark` | Optional termination, harness and cable details |
| `section`, `length`, `article`, `note` | Source values. Use square millimetres for cross-section and metres for length. |
| `kind` | `normal`, `screen`, `reserve`, `open` or `pe` |
| `verify`, `source_ref`, `source_key` | Optional verification state, source reference and stable row key |

Preserve source identifiers across revisions. Leave unknown values blank and record the missing evidence in the source review.

## Cabinet type packages

Choose **Menu → Engineering tools → Install cabinet type package** to add a type to the catalog. A `.cabinet.zip` package contains a `type.json` manifest, `route.json`, `parts.csv` and `wires.csv`. The manifest names the type and revision, describes applicable optional assets and stores a SHA-256 digest and byte size for each file. Stage fields in the tables are one-based.

The training package also includes the following optional files.

- `objects.csv` links stage items to bill-of-materials rows, parent assemblies and device cards.
- `passport.csv` supplies equipment, quantities and serial-number requirements.
- `model/model.json` declares compatible 3D schemas and the 2D layout. Its tables link device designators to locations and 3D node IDs.
- `qa/tp.json` and `qa/route_card.json` provide linked process and inspection steps.

[The training asset generator](../tools/build_training_data.py) shows exact headers and values. The Android importer checks archive paths, file size, hashes, row keys and cross-references before activation.

## 3D packages

The cabinet model package contains `cabinet3d.json`, `cabinet.scene.json` and `cabinet.glb`. The scene manifest maps named glTF nodes to parts, device designators and visibility groups. Connector models use a separate manifest and GLB per device. The model's type, variant and optional revision must match the cabinet and its model profile.

The bundled 3D sample contains only the enclosure. The fictional devices are shown on the 2D layout, not as installed equipment in 3D. To add a model of your own, use the cabinet or connector import option in the **3D models** section of **More**, not the CSV importer. Match the package to the cabinet and keep the designators aligned with the connection table and parts list.

## Backups and exports

Create a full backup from **More → Backups** before replacing or moving a working database. A full ZIP includes the local data, required type packages and available evidence files. The restore review checks the package and asks which data to apply before writing changes. Check the completion message for missing files before relying on the backup. Treat the ZIP and exported reports as readable files. Keep them in an access-controlled location. A checksum detects changes; it does not encrypt data or authenticate the source.

Use label CSV for print jobs, XLSX for the activity log, and the document screen for available PDF and DOCX exports.

## Portable browser files

[The browser builder](../tools/build_portable.py) takes a UTF-8 CSV with unique headers. Include `core` or `cable` and `from_point` or `to_point`. Use the [pump panel CSV](../app/src/main/assets/examples/pump-panel-rev-a.csv) as the example for this tool. The resulting HTML embeds the entire table, including notes, in readable form.

**Save work · JSON** stores one panel's marks, measurements and notes. **Restore work** opens a separate panel and rejects a different source revision. The revision is a SHA-256 digest of the original CSV bytes, so changing line endings also changes it. **Export measurements** produces a CSV report, not a restorable copy. Neither file replaces an Android backup.
