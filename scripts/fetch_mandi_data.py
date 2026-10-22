#!/usr/bin/env python3
"""Download AMIS-attributed mandi price records from the documented provider API.

Catalog endpoints are public; historical price requests require PAKDATAHUB_API_KEY.
Every raw response is saved before its records are combined.
"""
import argparse
import calendar
import json
import os
import time
from datetime import datetime, timezone
from pathlib import Path

import requests

BASE = "https://api.pakdatahub.com/v1/agri"
OUT = Path(__file__).resolve().parents[1] / "data" / "raw" / "pakdatahub"


def get_json(session, url, params=None, headers=None):
    response = session.get(url, params=params, headers=headers, timeout=60)
    response.raise_for_status()
    payload = response.json()
    if payload.get("success") is False:
        raise RuntimeError(f"API error: {payload}")
    return payload


def month_ranges(start, end):
    start_date = datetime.fromisoformat(start).date().replace(day=1)
    end_date = datetime.fromisoformat(end).date()
    while start_date <= end_date:
        last_day = calendar.monthrange(start_date.year, start_date.month)[1]
        month_end = start_date.replace(day=last_day)
        yield max(start, start_date.isoformat()), min(end, month_end.isoformat())
        if start_date.month == 12:
            start_date = start_date.replace(year=start_date.year + 1, month=1)
        else:
            start_date = start_date.replace(month=start_date.month + 1)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--from", dest="start", default="2018-01-01")
    parser.add_argument("--to", dest="end", default=datetime.now(timezone.utc).date().isoformat())
    parser.add_argument("--province", default="Punjab")
    parser.add_argument("--pause", type=float, default=0.25, help="seconds between price requests")
    parser.add_argument("--commodities", nargs="*", help="optional commodity slugs; default downloads every listed commodity")
    args = parser.parse_args()
    key = os.environ.get("PAKDATAHUB_API_KEY")
    if not key:
        raise SystemExit("Set PAKDATAHUB_API_KEY first; see docs/data-sources.md.")
    OUT.mkdir(parents=True, exist_ok=True)
    session = requests.Session()
    session.headers.update({"X-API-Key": key, "User-Agent": "KisaanMadad-data-ingest/0.1 (research)"})
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    markets_payload = get_json(session, f"{BASE}/markets", {"province": args.province})
    commodities_payload = get_json(session, f"{BASE}/commodities", {"province": args.province})
    markets = markets_payload.get("data", [])
    commodities = commodities_payload.get("data", [])
    (OUT / f"markets_{stamp}.json").write_text(json.dumps(markets_payload, ensure_ascii=False, indent=2), encoding="utf-8")
    (OUT / f"commodities_{stamp}.json").write_text(json.dumps(commodities_payload, ensure_ascii=False, indent=2), encoding="utf-8")
    if args.commodities:
        selected = set(args.commodities)
        commodities = [c for c in commodities if c.get("slug") in selected]
        missing = selected - {c.get("slug") for c in commodities}
        if missing:
            raise SystemExit(f"Unknown commodity slugs: {', '.join(sorted(missing))}")
    manifest = {"source": "PakDataHub API; underlying source documented as AMIS Punjab", "source_url": "https://api.pakdatahub.com/v1/agri/prices", "from": args.start, "to": args.end, "province": args.province, "retrieved_at_utc": datetime.now(timezone.utc).isoformat(), "responses": []}
    for commodity in commodities:
        slug = commodity.get("slug") or str(commodity.get("commodity_id"))
        total = 0
        for start, end in month_ranges(args.start, args.end):
            payload = get_json(session, f"{BASE}/prices", {"commodity": slug, "from": start, "to": end, "limit": 10000, "sort": "asc"})
            path = OUT / f"prices_{slug}_{start[:7]}_{stamp}.json"
            path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
            count = payload.get("count", len(payload.get("data", [])))
            if count >= 10000:
                raise RuntimeError(f"Response limit reached for {slug} in {start[:7]}; split this month into smaller ranges.")
            manifest["responses"].append({"commodity": slug, "from": start, "to": end, "file": path.name, "count": count})
            total += count
            time.sleep(args.pause)
        print(f"Saved {slug}: {total} rows")
    (OUT / f"manifest_{stamp}.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Raw responses saved under {OUT}")


if __name__ == "__main__":
    main()
