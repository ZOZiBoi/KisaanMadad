#!/usr/bin/env python3
"""Fetch NASA POWER daily agro-meteorology for the app's district centroids.

Points are the district centroids the Android app uses (frontend Models.kt `Districts`), grouped
into the main growing belts for each crop. Raw API responses are kept under
data/raw/nasa_power/; a tidy daily table is written to data/processed/nasa_power_daily.csv.
NASA POWER publishes with a lag of a few days; days not yet available are left missing.

Requests are made one year at a time; kisaanmadad.weather.fetch_daily corrects the POWER
precipitation unit bug (24x too large in responses that include GEOS-IT days). Corrected values
match MERRA-2-only requests exactly, and a climatology check below refuses to write if the
behaviour changes.
"""
import argparse
import json
import sys
import time
from datetime import date, datetime, timezone
from pathlib import Path

import pandas as pd
import requests

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad.weather import DISTRICT_POINTS, fetch_daily  # noqa: E402

RAW = ROOT / "data" / "raw" / "nasa_power"
OUTPUT = ROOT / "data" / "processed" / "nasa_power_daily.csv"


# Plausible 1991-2009 median annual rainfall (mm) at Lahore; outside this, refuse to write.
LAHORE_ANNUAL_RAIN_RANGE = (300, 1200)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--start", default="1991-01-01", help="1991-2009 forms the climatology baseline")
    parser.add_argument("--end", default=date.today().isoformat())
    args = parser.parse_args()
    start, end = date.fromisoformat(args.start), date.fromisoformat(args.end)
    RAW.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    session = requests.Session()
    session.headers.update({"User-Agent": "KisaanMadad-data-ingest/0.1 (research)"})
    frames = []
    for name in DISTRICT_POINTS:
        chunks = []
        for year in range(start.year, end.year + 1):
            chunk_start, chunk_end = max(start, date(year, 1, 1)), min(end, date(year, 12, 31))
            payload, frame = fetch_daily(session, name, chunk_start, chunk_end)
            (RAW / f"nasa_power_{name}_{year}_{stamp}.json").write_text(json.dumps(payload), encoding="utf-8")
            chunks.append(frame)
            time.sleep(0.3)
        frame = pd.concat(chunks, ignore_index=True)
        frames.append(frame)
        last = frame.dropna(subset=["T2M"])["date"].max()
        print(f"{name}: {len(frame):,} days, latest available {last.date()}, "
              f"precipitation rescaled for {int(frame['precip_scale_corrected'].sum())} GEOS-IT-era days", flush=True)
    data = pd.concat(frames, ignore_index=True)
    base = data.loc[(data["district"] == "lahore") & data["date"].dt.year.between(1991, 2009)]
    annual = base.groupby(base["date"].dt.year)["PRECTOTCORR"].sum().median()
    if not LAHORE_ANNUAL_RAIN_RANGE[0] <= annual <= LAHORE_ANNUAL_RAIN_RANGE[1]:
        raise SystemExit(f"Implausible Lahore median annual rainfall {annual:.0f} mm; NASA POWER units may have changed")
    print(f"Check: Lahore median annual rainfall 1991-2009 = {annual:.0f} mm")
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    data.to_csv(OUTPUT, index=False, date_format="%Y-%m-%d")
    print(f"Wrote {OUTPUT} ({len(data):,} rows)")


if __name__ == "__main__":
    main()
