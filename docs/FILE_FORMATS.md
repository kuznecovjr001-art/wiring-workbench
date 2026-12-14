# Data formats

Electromontazh associates each cabinet instance with a type, variant and revision. Import from **More → Data imports** with **Engineering mode** enabled. Review the import preview, resolve errors against the source, then apply the table to the intended cabinet.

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

A `.cabinet.zip` package contains a `type.json` manifest, `route.json`, `parts.csv` and `wires.csv`. The manifest names the type and revision, describes applicable optional assets and stores a SHA-256 digest and byte size for each file. Stage fields in the tables are one-based.

The training package also includes the following optional files.

- `objects.csv` links stage items to bill-of-materials rows, parent assemblies and device cards.
- `passport.csv` supplies equipment, quantities and serial-number requirements.
- `model/model.json` declares compatible 3D schemas and the 2D layout. Its tables link device designators to locations and 3D node IDs.
- `qa/tp.json` and `qa/route_card.json` provide linked process and inspection steps.

[The training asset generator](../tools/build_training_data.py) shows exact headers and values. The Android importer checks archive paths, file size, hashes, row keys and cross-references before activation.

## 3D packages

The cabinet model package contains `cabinet3d.json`, `cabinet.scene.json` and `cabinet.glb`. The scene manifest maps named glTF nodes to parts, device designators and visibility groups. Connector models use a separate manifest and GLB per device. The model's type, variant and optional revision must match the cabinet and its model profile.

Use **More → Data imports** to add compatible cabinet and connector models. Select a matching instance to open its model. Keep the 3D designators aligned with the connection table and parts list.

## Backups and exports

Create a full backup from **More → Backups** before replacing or moving a working database. A full ZIP includes the local data, required type packages and available evidence files. The restore review checks the package and asks which data to apply before writing changes. Keep backup files private if they contain factory data, actual serial numbers, operator names or photos.

Use label CSV for print jobs, XLSX for the activity log, and the document screen for available PDF and DOCX exports.
