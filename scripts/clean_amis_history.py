#!/usr/bin/env python3
"""Normalize preserved AMIS annual CSV exports into a sparse training dataset."""
import argparse
import re
from datetime import datetime, timezone
from pathlib import Path

import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / "data" / "raw" / "amis"
DEFAULT_OUTPUT_DIR = ROOT / "data" / "processed"
SOURCE_URL = "http://www.amis.pk/Reports/YearMonthWiseDrillDown.aspx"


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
        "category": "Grains and cotton",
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
    discovered = sorted(args.input_dir.glob("amis_punjab_prices_*.csv"))
    if not discovered:
        raise SystemExit(f"No AMIS annual CSV exports found in {args.input_dir}; run fetch_amis_history.py first.")
    latest_by_year = {}
    for path in discovered:
        match = re.search(r"amis_punjab_prices_(\d{4})_", path.name)
        if match:
            year = int(match.group(1))
            if year not in latest_by_year or path.name > latest_by_year[year].name:
                latest_by_year[year] = path
    files = [latest_by_year[year] for year in sorted(latest_by_year)]
    print(f"Using latest annual export for {len(files)} years ({len(discovered) - len(files)} superseded snapshots skipped).")
    years = sorted({int(match.group(1)) for path in files if (match := re.search(r"amis_punjab_prices_(\d{4})_", path.name))})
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

    data = data.sort_values(["market_slug", "commodity_slug", "date"]).reset_index(drop=True)
    prev = data.groupby(["market_slug", "commodity_slug"], sort=False)["fqp"].shift(1)
    next_ = data.groupby(["market_slug", "commodity_slug"], sort=False)["fqp"].shift(-1)
    neighbor_close = (prev - next_).abs() <= 0.25 * pd.concat([prev, next_], axis=1).min(axis=1)
    isolated_high = (data["fqp"] > 4 * prev) & (data["fqp"] > 4 * next_) & neighbor_close
    isolated_low = (data["fqp"] < 0.25 * prev) & (data["fqp"] < 0.25 * next_) & neighbor_close
    outlier = (isolated_high | isolated_low).fillna(False)
    data.loc[outlier, "needs_review"] = True
    data.loc[outlier & data["review_reason"].eq(""), "review_reason"] = "isolated_day_price_spike"
    data["date"] = data["date"].dt.strftime("%Y-%m-%d")
    ordered = ["date", "market_id", "market", "market_slug", "district", "province", "region", "commodity_id", "commodity", "commodity_slug", "crop", "category", "fqp", "min_price", "max_price", "quantity", "unit", "fqp_pkr_per_kg", "source", "source_url", "retrieved_at_utc", "raw_file", "needs_review", "review_reason"]
    output_path.parent.mkdir(parents=True, exist_ok=True)
    data[ordered].to_csv(output_path, index=False)
    data.loc[data["needs_review"], ordered].to_csv(output_path.with_name(output_path.stem + "_review.csv"), index=False)
    invalid_rows.to_csv(output_path.with_name(output_path.stem + "_invalid_rows.csv"), index=False)
    missing_price_rows.to_csv(output_path.with_name(output_path.stem + "_missing_price_rows.csv"), index=False)
    conflict_rows.to_csv(output_path.with_name(output_path.stem + "_duplicate_conflicts.csv"), index=False)
    print(f"Clean rows: {len(data):,}; source rows with missing price: {len(missing_price_rows):,}; invalid rows: {len(invalid_rows):,}")
    print(f"Markets: {data['market_slug'].nunique():,}; commodities: {data['commodity_slug'].nunique():,}")
    print(f"Dates: {data['date'].min()} to {data['date'].max()}; flagged for review: {int(data['needs_review'].sum()):,}")
    print(f"Wrote {output_path}")


if __name__ == "__main__":
    main()
