#!/usr/bin/env python3
"""Normalize preserved AMIS annual CSV exports into a sparse training dataset."""
import argparse
import re
from datetime import datetime, timezone
from pathlib import Path

import json
import sys

import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad.sanitize import resolve_conflicts, sanitize  # noqa: E402

RAW = ROOT / "data" / "raw" / "amis"
DEFAULT_OUTPUT_DIR = ROOT / "data" / "processed"
SOURCE_URL = "http://www.amis.pk/Reports/YearMonthWiseDrillDown.aspx"
# One file prefix per fetch scope (scripts/fetch_amis_history.py --scope).
EXPORT_PATTERN = re.compile(r"(amis_punjab_(?:prices|vegetables))_(\d{4})_")
VEGETABLES = {"tomato", "onion", "potato"}


def slug(value):
    value = value.casefold().replace("\u00a0", " ")
    return re.sub(r"[^a-z0-9]+", "_", value).strip("_")


def parse_export(path, retrieved_at):
    source = pd.read_csv(path, encoding="utf-8-sig", dtype=str, skip_blank_lines=True)
    expected = {"textbox3", "Month", "Year", "Date", "CropNameUrdu", "textbox2"}
    if not expected.issubset(source.columns):
        raise ValueError(f"Unexpected AMIS columns in {path.name}: {list(source.columns)}")
    market = source["textbox3"].fillna("").str.replace(r"\s+View Graph\s*$", "", regex=True).str.strip()
    commodity = source["CropNameUrdu"].fillna("").str.replace("\u00a0", " ", regex=False).str.replace(r"\s+", " ", regex=True).str.strip()
    price_text = source["textbox2"].fillna("").str.replace(",", "", regex=False).str.strip()
    missing_price = price_text.str.casefold().isin({"", "na", "n/a", "null", "-"})
    price = pd.to_numeric(price_text.mask(missing_price), errors="coerce")
    date = pd.to_datetime(source["Date"], format="%d-%B-%Y", errors="coerce")
    lower = commodity.str.casefold()
    crop = pd.Series("other", index=source.index, dtype="string")
    crop.loc[lower.str.contains("wheat", na=False)] = "wheat"
    crop.loc[lower.str.contains("cotton", na=False)] = "cotton"
    crop.loc[lower.str.contains("rice|paddy", regex=True, na=False)] = "rice"
    crop.loc[lower.eq("tomato")] = "tomato"
    crop.loc[lower.eq("onion")] = "onion"
    crop.loc[lower.eq("potato fresh")] = "potato"
    category = crop.map(lambda c: "Vegetables" if c in VEGETABLES else "Grains and cotton")
    return pd.DataFrame({
        "date": date.dt.strftime("%Y-%m-%d"),
        "market_id": pd.NA,
        "market": market,
        "market_slug": market.map(slug),
        "district": pd.NA,
        "province": "Punjab",
        "region": "Punjab",
        "commodity_id": pd.NA,
        "commodity": commodity,
        "commodity_slug": commodity.map(slug),
        "crop": crop,
        "category": category,
        "fqp": price,
        "min_price": pd.NA,
        "max_price": pd.NA,
        "quantity": pd.NA,
        "unit": "pkr_per_100kg",
        "fqp_pkr_per_kg": price / 100,
        "source": "AMIS Punjab",
        "source_url": SOURCE_URL,
        "retrieved_at_utc": retrieved_at,
        "raw_file": path.name,
        "source_price_missing": missing_price,
        "source_price_text": price_text,
    })


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--input-dir", type=Path, default=RAW)
    parser.add_argument("--output", type=Path, default=None)
    args = parser.parse_args()
    discovered = sorted(path for path in args.input_dir.glob("amis_punjab_*.csv") if EXPORT_PATTERN.match(path.name))
    if not discovered:
        raise SystemExit(f"No AMIS annual CSV exports found in {args.input_dir}; run fetch_amis_history.py first.")
    latest = {}
    for path in discovered:
        scope, year = EXPORT_PATTERN.match(path.name).groups()
        key = (scope, int(year))
        if key not in latest or path.name > latest[key].name:
            latest[key] = path
    files = [latest[key] for key in sorted(latest)]
    print(f"Using the latest export per scope and year: {len(files)} files ({len(discovered) - len(files)} superseded snapshots skipped).")
    years = sorted({year for _, year in latest})
    output_path = args.output or DEFAULT_OUTPUT_DIR / f"mandi_prices_{years[0]}_{years[-1]}.csv"
    retrieved_at = datetime.now(timezone.utc).isoformat()
    data = pd.concat([parse_export(path, retrieved_at) for path in files], ignore_index=True)
    invalid = data["date"].isna() | data["market"].eq("") | data["commodity"].eq("") | (data["fqp"].isna() & ~data["source_price_missing"])
    invalid_rows = data.loc[invalid].copy()
    data = data.loc[~invalid].copy()
    missing_price_rows = data.loc[data["source_price_missing"]].copy()
    data = data.loc[~data["source_price_missing"]].copy()
    data["date"] = pd.to_datetime(data["date"])
    key = ["date", "market_slug", "commodity_slug"]
    data["needs_review"] = data["fqp"].le(0)
    data["review_reason"] = data["needs_review"].map(lambda flagged: "non_positive_price" if flagged else "")

    duplicate_mask = data.duplicated(key, keep=False)
    conflicts = data.loc[duplicate_mask].sort_values(key).copy()
    conflicting_keys = conflicts.groupby(key, dropna=False)["fqp"].nunique().loc[lambda values: values > 1].index
    if len(conflicting_keys):
        conflicting_index = pd.MultiIndex.from_frame(data[key]).isin(conflicting_keys)
        data.loc[conflicting_index, "needs_review"] = True
        data.loc[conflicting_index, "review_reason"] = "conflicting_duplicate_prices"
        conflict_rows = data.loc[conflicting_index].copy()
        data = data.loc[~conflicting_index].copy()
    else:
        conflict_rows = conflicts.iloc[0:0].copy()
    data = data.drop_duplicates(key, keep="first")

    # Repair unit/decimal slips and exclude unexplained deviations (kisaanmadad/sanitize.py),
    # then settle conflicting duplicates against the sanitized neighbours.
    data = sanitize(data)
    conflict_rows["fqp_source"] = conflict_rows["fqp"]
    resolved, conflict_rows = resolve_conflicts(data, conflict_rows)
    if not resolved.empty:
        data = pd.concat([data, resolved], ignore_index=True)
    data = data.sort_values(["market_slug", "commodity_slug", "date"]).reset_index(drop=True)
    data["fqp_pkr_per_kg"] = data["fqp"] / 100
    data["date"] = data["date"].dt.strftime("%Y-%m-%d")
    ordered = ["date", "market_id", "market", "market_slug", "district", "province", "region", "commodity_id", "commodity", "commodity_slug", "crop", "category", "fqp", "fqp_source", "correction", "min_price", "max_price", "quantity", "unit", "fqp_pkr_per_kg", "source", "source_url", "retrieved_at_utc", "raw_file", "needs_review", "review_reason"]
    output_path.parent.mkdir(parents=True, exist_ok=True)
    data[ordered].to_csv(output_path, index=False)
    data.loc[data["needs_review"], ordered].to_csv(output_path.with_name(output_path.stem + "_review.csv"), index=False)
    invalid_rows.to_csv(output_path.with_name(output_path.stem + "_invalid_rows.csv"), index=False)
    missing_price_rows.to_csv(output_path.with_name(output_path.stem + "_missing_price_rows.csv"), index=False)
    conflict_rows.to_csv(output_path.with_name(output_path.stem + "_duplicate_conflicts.csv"), index=False)
    data.loc[data["correction"].ne(""), ordered].to_csv(output_path.with_name(output_path.stem + "_corrections.csv"), index=False)
    report = {
        "clean_rows": int((~data["needs_review"]).sum()),
        "corrected_rows": data.loc[data["correction"].ne("")].groupby("correction").size().astype(int).to_dict(),
        "excluded_rows": data.loc[data["needs_review"]].groupby("review_reason").size().astype(int).to_dict(),
        "unresolved_duplicate_conflict_rows": int(len(conflict_rows)),
        "source_rows_with_missing_price": int(len(missing_price_rows)),
        "invalid_rows": int(len(invalid_rows)),
        "by_crop": {
            str(crop): {
                "clean": int((~group["needs_review"]).sum()),
                "corrected": int(group["correction"].ne("").sum()),
                "excluded": int(group["needs_review"].sum()),
            }
            for crop, group in data.groupby("crop")
        },
    }
    output_path.with_name(output_path.stem + "_sanitization_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    print(f"Clean rows: {len(data):,}; source rows with missing price: {len(missing_price_rows):,}; invalid rows: {len(invalid_rows):,}")
    print(f"Markets: {data['market_slug'].nunique():,}; commodities: {data['commodity_slug'].nunique():,}")
    print(f"Dates: {data['date'].min()} to {data['date'].max()}; flagged for review: {int(data['needs_review'].sum()):,}")
    print(f"Wrote {output_path}")


if __name__ == "__main__":
    main()
