"""Build a self-contained offline browser viewer from a connection CSV."""

import argparse
import csv
import hashlib
from html import escape
import io
import json
from pathlib import Path
import tempfile

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web"
SAMPLE = ROOT / "app/src/main/assets/examples/pump-panel-rev-a.csv"


def build(source, title):
    with source.open("rb") as stream:
        raw = stream.read(8 * 1024 * 1024 + 1)
    if len(raw) > 8 * 1024 * 1024:
        raise ValueError("The connection table exceeds 8 MB.")
    content = raw.decode("utf-8-sig")
    try:
        dialect = csv.Sniffer().sniff(content[:8192], delimiters=",;\t")
    except csv.Error:
        dialect = csv.excel
    reader = csv.DictReader(io.StringIO(content), dialect=dialect, strict=True)
    names = reader.fieldnames or []
    if len(set(names)) != len(names) or not ({"core", "cable"}.intersection(names)
                                               and {"from_point", "to_point"}.intersection(names)):
        raise ValueError("Use unique column names and include core or cable and from_point or to_point.")
    rows, seen = [], set()
    for number, row in enumerate(reader, 1):
        if number > 20_000 or None in row or None in row.values():
            raise ValueError(f"Check the number of cells in row {number + 1} and the 20,000-row limit.")
        row = {key: value.strip() for key, value in row.items()}
        if not (row.get("core") or row.get("cable")):
            raise ValueError(f"Missing conductor or cable in row {number + 1}.")
        row["id"] = row.get("source_key") or f"row-{number}"
        if row["id"] in seen:
            raise ValueError(f"Duplicate row key in row {number + 1}.")
        seen.add(row["id"])
        row["kind"] = row.get("kind", "").lower() or "normal"
        rows.append(row)
    if not rows:
        raise ValueError("The table must contain at least one connection.")

    dataset = json.dumps({"title": title, "revision": hashlib.sha256(raw).hexdigest(), "rows": rows})
    # Delimiters in user data must stay inside the JSON script element.
    dataset = dataset.replace("<", "\\u003c")
    html = (WEB / "index.html").read_text(encoding="utf-8")
    css = (WEB / "workbench.css").read_text(encoding="utf-8")
    js = "\n".join((WEB / name).read_text(encoding="utf-8") for name in ("workbench-model.js", "workbench.js"))
    # Keep notices readable without a connection. Add untrusted CSV data last so
    # a matching placeholder inside a note cannot alter the generated document.
    for name in ("NOTICE", "LICENSE"):
        text = (ROOT / name).read_text(encoding="utf-8")
        html = html.replace(f"<!-- {name} -->", escape(text, quote=False))
    return html.replace("/* CSS */", css).replace("/* APP */", js).replace("/* DATA */", dataset)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, default=SAMPLE)
    parser.add_argument("--title", default="Pump panel, revision A")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.input.resolve() == args.output.resolve():
        parser.error("Choose a separate output file.")
    try:
        html = build(args.input, args.title)
    except (OSError, UnicodeError, csv.Error, ValueError) as error:
        parser.error(str(error))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="\n",
                                     dir=args.output.parent, delete=False) as stream:
        stream.write(html)
        temp = Path(stream.name)
    try:
        temp.replace(args.output)
    finally:
        temp.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
