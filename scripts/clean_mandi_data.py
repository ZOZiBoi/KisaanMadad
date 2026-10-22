#!/usr/bin/env python3"""Normalize saved mandi API responses into a sparse, model-ready CSV."""
import argparse
import json
from datetime import datetime, timezone
from pathlib import Path

import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / "data" / "raw" / "pakdatahub"
OUT = ROOT / "data" / "processed"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--input-dir", type=Path, default=RAW)
    parser.add_argument("--output", type=Path, default=OUT / "mandi_prices.csv")
    args = parser.parse_args()
    files = sorted(args.input_dir.glob("prices_*.json"))
    if not files:
        raise SystemExit(f"No raw prices_*.json files found in {args.input_dir}")
    retrieved = datetime.now(timezone.utc).isoformat()
    rows = []
    for path in files:
        payload = json.loads(path.read_text(encoding="utf-8"))
        for row in payload.get("data", []):
            row = dict(row)
            rows.append({
                "date": row.get("date"), "market_id": row.get("market_id"),
                "market": row.get("market"), "market_slug": row.get("market_slug"),
                "district": row.get("district"), "province": row.get("province"), "region": row.get("region"),
                "commodity_id": row.get("commodity_id"), "commodity": row.get("commodity"),
                "commodity_slug": row.get("commodity_slug"), "crop": row.get("crop"), "category": row.get("category"),
                "fqp": row.get("fqp"), "min_price": row.get("min"), "max_price": row.get("max"),
                "quantity": row.get("quantity"), "unit": row.get("unit"),
                "fqp_pkr_per_kg": row.get("fqp_per_kg"),
                "source": payload.get("source", "AMIS Punjab via PakDataHub"),
                "source_url": "https://api.pakdatahub.com/v1/agri/prices", "retrieved_at_utc": retrieved,
                "raw_file": path.name,
            })
    df = pd.DataFrame(rows)
    df["date"] = pd.to_datetime(df["date"], errors="coerce").dt.strftime("%Y-%m-%d")
    for col in ("fqp", "min_price", "max_price", "quantity", "fqp_pkr_per_kg"):
        df[col] = pd.to_numeric(df[col], errors="coerce")
    df = df.dropna(subset=["date", "market_id", "commodity_id"])
    df = df.drop_duplicates(["date", "market_id", "commodity_id"], keep="last")
    df = df.sort_values(["date", "market_id", "commodity_id"]).reset_index(drop=True)
    # Preserve questionable observations and make them reviewable; no blind clipping.
    df["needs_review"] = (df["fqp"].le(0) | (df["min_price"].notna() & df["max_price"].notna() & (df["min_price"] > df["max_price"])))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(args.output, index=False)
    review_path = args.output.with_name(args.output.stem + "_review.csv")
    df.loc[df["needs_review"]].to_csv(review_path, index=False)
    print(f"Wrote {len(df)} unique observations to {args.output}; {int(df[needs_review].sum())} flagged for review.")


if __name__ == "__main__":
    main()
