# Connection tables and work copies

Use the approved revision of your own wiring table and label it with a panel or work order number in the app. The fictional pump panel shows example rows.

## CSV

Use UTF-8 with a header row and one conductor or operation per row. Standard CSV quoting applies to commas, quotes, and line breaks inside a cell. English display headings and the following stable column names are accepted.

| Columns | Meaning |
| --- | --- |
| `core`, `cable` | Provide a conductor identifier or cable identifier |
| `from_point`, `to_point` | Provide at least one endpoint column |
| `from_pin`, `to_pin`, `from_place`, `to_place` | Pin and physical mounting location for each end |
| `termin_a`, `termin_b`, `harness`, `cable_mark` | Optional termination, harness, and cable description |
| `section`, `length`, `article`, `note` | Optional values from the source table |
| `kind` | `normal`, `screen`, `reserve`, `open`, or `pe` |
| `source_ref`, `source_key` | Optional reference to the original record and stable row key |

Operations with an unrecognised type remain available for review. Resolve them against the source before applying a work mark.

## HTML and JSON

Import one HTML table with one cell per column. **Share HTML** exports a searchable table without private field records. **Save HTML with measurements and notes** includes the selected panel's field records. Check the content before sharing it.

**Save work · JSON** preserves the selected panel's table, work marks, measurements, and location notes. Open it through **Connection tables**. Work copies are separate from print queues. Save measurement CSV for reporting and label CSV for printing.

Create a new panel from a table when starting a separate unit. If the panel number already exists, confirm the imported copy before opening it. Import after a revision change preserves the previous table as a separate record.
