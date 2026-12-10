#!/usr/bin/env python3
"""Export AMIS Punjab's public daily historical prices for one commodity scope.

AMIS serves this report through an ASP.NET ReportViewer. The script selects one
year, all months, all Punjab markets, and the scope's commodities, then downloads
the viewer's CSV export. Scopes: `grains` (wheat, seed cotton, rice and paddy) and
`vegetables` (tomato, onion, fresh potato). Each scope has its own file prefix, so a
new export of one scope never replaces the other. Original annual exports are kept
under data/raw/amis/ and must not be edited.
"""
import argparse
import csv
import hashlib
import json
import re
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urljoin

import requests
from bs4 import BeautifulSoup

REPORT_URL = "http://www.amis.pk/Reports/YearMonthWiseDrillDown.aspx"
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "data" / "raw" / "amis"
BASE = "ReportViewer1$ctl08$"
OUT_OF_PUNJAB = {"Karachi", "Gwadar", "Hyderabad", "Quetta"}
SCOPES = {
    "grains": {
        "prefix": "amis_punjab_prices",
        "description": "Wheat, Seed Cotton (Phutti), all rice and paddy variants",
        "predicate": lambda name: any(token in name.casefold() for token in ("wheat", "cotton", "rice", "paddy"))
        and "straw" not in name.casefold(),
    },
    "vegetables": {
        "prefix": "amis_punjab_vegetables",
        "description": "Tomato, Onion, Potato Fresh",
        "predicate": lambda name: name in {"Tomato", "Onion", "Potato Fresh"},
    },
}


def page_state(html):
    soup = BeautifulSoup(html, "html.parser")
    form = soup.select_one("form")
    if form is None:
        raise RuntimeError("AMIS response did not contain the report form")
    fields = {
        element.get("name"): element.get("value", "")
        for element in form.select('input[type="hidden"][name]')
    }
    return soup, fields


def control_options(soup, prefix):
    options = []
    selector = f'input[type="checkbox"][name^="{prefix}$divDropDown$ctl"]'
    for element in soup.select(selector):
        name = element.get("name", "")
        if "HiddenIndices" in name:
            continue
        label = " ".join(element.parent.parent.get_text(" ", strip=True).split())
        index = int(name.rsplit("ctl", 1)[-1]) - 2
        options.append((label, index, name))
    return options


def select_options(soup, fields, prefix, *, labels=None, predicate=None, all_options=False, exclude=()):
    labels = set(labels or ())
    exclude = set(exclude)
    chosen = []
    indices = []
    for label, index, name in control_options(soup, prefix):
        if label == "(Select All)" or label in exclude:
            continue
        matches = all_options or label in labels or (predicate is not None and predicate(label))
        if matches:
            chosen.append(label)
            indices.append(str(index))
            fields[name] = "on"
    if labels and set(chosen) != labels:
        raise RuntimeError(f"AMIS filter {prefix}: missing options {sorted(labels - set(chosen))}")
    if not chosen:
        raise RuntimeError(f"AMIS filter {prefix}: no values selected")
    fields[prefix + "$txtValue"] = ";".join(chosen)
    fields[prefix + "$divDropDown$ctl01$HiddenIndices"] = ",".join(indices)
    return chosen


def post_view(session, fields):
    fields[BASE + "ctl00"] = "View Report"
    response = session.post(REPORT_URL, data=fields, timeout=180)
    response.raise_for_status()
    return response.text


def export_csv(session, report_html):
    match = re.search(r'"ExportUrlBase":"([^"]+)', report_html)
    if not match:
        raise RuntimeError("AMIS did not produce a report export URL")
    export_base = json.loads('"' + match.group(1) + '"').replace("\\u0026", "&")
    export_url = urljoin(REPORT_URL, export_base + "CSV")
    export = session.get(export_url, timeout=180)
    export.raise_for_status()
    if "text/csv" not in export.headers.get("content-type", "").lower():
        raise RuntimeError(f"AMIS returned unexpected export type: {export.headers.get('content-type')}")
    return export.content


def count_rows(csv_bytes):
    decoded = csv_bytes.decode("utf-8-sig", errors="replace")
    return sum(1 for row in csv.reader(decoded.splitlines()) if len(row) >= 6 and any(cell.strip() for cell in row)) - 1


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--start-year", type=int, default=2018)
    parser.add_argument("--end-year", type=int, default=2023)
    parser.add_argument("--pause", type=float, default=0.5, help="seconds between annual exports")
    parser.add_argument("--scope", choices=sorted(SCOPES), default="grains")
    args = parser.parse_args()
    if args.start_year > args.end_year:
        parser.error("--start-year must be less than or equal to --end-year")
    scope = SCOPES[args.scope]
    OUT.mkdir(parents=True, exist_ok=True)
    session = requests.Session()
    session.headers.update({"User-Agent": "KisaanMadad-data-ingest/0.1 (research; source AMIS Punjab)"})
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    manifest = {
        "source": "AMIS Punjab Economics & Marketing, Year/Month Wise Drill Down report",
        "source_url": REPORT_URL,
        "retrieved_at_utc": datetime.now(timezone.utc).isoformat(),
        "years": [args.start_year, args.end_year],
        "market_scope": "Punjab markets; excluded Karachi, Gwadar, Hyderabad, and Quetta",
        "scope": args.scope,
        "commodity_scope": scope["description"],
        "files": [],
    }
    for year in range(args.start_year, args.end_year + 1):
        response = session.get(REPORT_URL, timeout=60)
        response.raise_for_status()
        soup, fields = page_state(response.text)
        select_options(soup, fields, BASE + "ctl03", labels=[str(year)])
        year_html = post_view(session, fields)
        soup, fields = page_state(year_html)
        select_options(soup, fields, BASE + "ctl05", all_options=True)
        markets = select_options(soup, fields, BASE + "ctl07", all_options=True, exclude=OUT_OF_PUNJAB)
        commodities = select_options(
            soup,
            fields,
            BASE + "ctl09",
            predicate=scope["predicate"],
        )
        report_html = post_view(session, fields)
        csv_bytes = export_csv(session, report_html)
        rows = count_rows(csv_bytes)
        if rows <= 0:
            raise RuntimeError(f"AMIS returned no rows for {year}; refusing to treat an empty export as a dataset")
        path = OUT / f"{scope['prefix']}_{year}_{stamp}.csv"
        path.write_bytes(csv_bytes)
        record = {
            "year": year,
            "file": path.name,
            "rows": rows,
            "sha256": hashlib.sha256(csv_bytes).hexdigest(),
            "markets_selected": len(markets),
            "commodities_selected": commodities,
        }
        manifest["files"].append(record)
        print(f"Saved {year}: {rows:,} rows, {len(markets)} markets, {len(commodities)} commodities -> {path}", flush=True)
        time.sleep(args.pause)
    manifest_path = OUT / f"manifest_{args.scope}_{stamp}.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Manifest: {manifest_path}", flush=True)


if __name__ == "__main__":
    main()
