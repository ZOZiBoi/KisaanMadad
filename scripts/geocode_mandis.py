#!/usr/bin/env python3
"""Geocode AMIS market names to coordinates with OpenStreetMap Nominatim.

AMIS exports carry no market location. Each market slug is looked up once, restricted to Punjab,
Pakistan, and written to reference/mandi_locations.csv with the matched OSM place so every row can
be reviewed. Respect Nominatim's usage policy: one request per second, identifying User-Agent.
Run again only when new markets appear; existing rows are kept unless --refresh is given.
"""
import argparse
import sys
import time
from pathlib import Path

import pandas as pd
import requests

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad.weather import DISTRICT_POINTS  # noqa: E402

HISTORY = ROOT / "data" / "processed" / "mandi_prices_2010_2026.csv"
OUTPUT = ROOT / "reference" / "mandi_locations.csv"
NOMINATIM = "https://nominatim.openstreetmap.org/search"
# Punjab, Pakistan (lon_min, lat_max, lon_max, lat_min) for the Nominatim viewbox.
PUNJAB_VIEWBOX = (69.2, 34.1, 75.5, 27.6)
# Only settlements; roads, shops and banks named after a town are not the town.
PLACE_TYPES = {"city", "town", "village", "suburb", "hamlet", "municipality", "neighbourhood", "quarter", "county", "state_district"}

# AMIS spellings that OSM knows differently.
QUERY_NAMES = {
    "dgkhan": "Dera Ghazi Khan",
    "ahmadpureast": "Ahmedpur East",
    "phularwan": "Phularwan, Sargodha",
    "khairpurtamewali": "Khairpur Tamewali",
    "shahrsultan": "Shahr Sultan",
    "lahore_singhpura": "Lahore",
    "kotmoman": "Kot Momin",
    "sanglahill": "Sangla Hill",
    "ttsingh": "Toba Tek Singh",
    "sraialamgir": "Sarai Alamgir",
    "fortabas": "Fort Abbas",
    "bhakhar": "Bhakkar",
    "badomalhi": "Baddomalhi",
    "patoki": "Pattoki",
    "narangmandi": "Narang Mandi",
    "jalalpurjattan": "Jalalpur Jattan",
    "kalurkot": "Kalur Kot",
    "muzafarghar": "Muzaffargarh",
    "mandibahaudin": "Mandi Bahauddin",
    "rahimyarkhan": "Rahim Yar Khan",
    "pakpattan": "Pakpattan",
    "lalamusa": "Lala Musa",
    "jampur": "Jampur",
    "rajanpur": "Rajanpur",
    "nankana": "Nankana Sahib",
    "pindibhattian": "Pindi Bhattian",
    "kotchutta": "Kot Chutta",
    "taunsasharif": "Taunsa",
    "katchalahore": "Lahore",
    "multanroadlahore": "Lahore",
    "khanewal": "Khanewal",
    "haroonabad": "Haroonabad",
    "bahawalnagar": "Bahawalnagar",
    "chishtian": "Chishtian",
    "hasilpur": "Hasilpur",
    "liaqatpur": "Liaquatpur",
    "sadiqabad": "Sadiqabad",
    "khanpur": "Khanpur, Rahim Yar Khan District",
    "jampur": "Jampur, Rajanpur District",
    "sadiqabad": "Sadiqabad, Rahim Yar Khan District",
    "minchanabad": "Minchinabad",
    "chistian": "Chishtian",
    "shujaabad": "Shujabad",
    "gujarkhan": "Gujar Khan",
    "pasroor": "Pasrur",
    "fatehpur": "Fatehpur, Layyah District",
    "alipurchatta": "Ali Pur Chattha",
    "chackjhumra": "Chak Jhumra",
    "chuasaidanshah": "Choa Saidan Shah",
    "hasalpur": "Hasilpur",
    "hasanabdal": "Hasan Abdal",
    "havelilakha": "Haveli Lakha",
    "hujrashahmuqeem": "Hujra Shah Muqeem",
    "jalalpurpirwala": "Jalalpur Pirwala",
    "kachakhu": "Kacha Khuh",
    "kahrorpacca": "Kahror Pakka",
    "kotadu": "Kot Addu",
    "kotradhakishan": "Kot Radha Kishan",
    "mithatiwana": "Mitha Tiwana",
    "noshehrawirkan": "Nowshera Virkan",
    "phoolnagar": "Phool Nagar",
    "qadirpurrawan": "Qadirpur Raan",
    "qiladedarsingh": "Qila Didar Singh",
    "renalakhurd": "Renala Khurd",
    "shahjewana": "Shah Jiwana",
    "summandri": "Samundri",
    "warberten": "Warburton",
    "ahmadpureast": "Ahmedpur East",
    "phularwan": "Phularwan, Sargodha",
    "khairpurtamewali": "Khairpur Tamewali",
    "shahrsultan": "Shahr Sultan",
    "lahore_singhpura": "Lahore",
    "kamoke": "Kamoke",
    "mianchannu": "Mian Channu",
    "chichawatni": "Chichawatni",
    "depalpur": "Dipalpur",
}


def lookup(session, query):
    params = {
        "q": f"{query}, Punjab, Pakistan", "format": "jsonv2", "limit": 5, "countrycodes": "pk",
        "viewbox": ",".join(str(v) for v in PUNJAB_VIEWBOX), "bounded": 1,
    }
    response = session.get(NOMINATIM, params=params, timeout=30)
    response.raise_for_status()
    results = response.json()
    def rank(r):
        kind = r.get("addresstype") or r.get("type")
        if r.get("category") == "place" and kind in PLACE_TYPES:
            return 0  # the settlement itself
        if r.get("category") == "landuse" and kind in {"city", "town", "village"}:
            return 1  # the built-up area tagged as the town
        if r.get("category") == "boundary" and kind in {"city", "town", "subdistrict", "municipality"}:
            return 2  # city tehsil boundary; its centre is the city
        return None
    ranked = sorted((rank(r), i, r) for i, r in enumerate(results) if rank(r) is not None)
    return ranked[0][2] if ranked else None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--refresh", action="store_true", help="re-geocode markets already in the file")
    parser.add_argument("--only", nargs="*", default=[], help="re-geocode just these market slugs")
    args = parser.parse_args()
    markets = (
        pd.read_csv(HISTORY, usecols=["market", "market_slug"], low_memory=False)
        .drop_duplicates("market_slug").sort_values("market_slug")
    )
    existing = pd.read_csv(OUTPUT) if OUTPUT.is_file() and not args.refresh else pd.DataFrame(columns=["mandi_id"])
    existing = existing.loc[~existing["mandi_id"].isin(args.only)]
    done = set(existing["mandi_id"])
    session = requests.Session()
    session.headers.update({"User-Agent": "KisaanMadad-FYP/0.1 (agricultural research; mandi geocoding)"})
    rows = []
    for market in markets.itertuples():
        if market.market_slug in done:
            continue
        query = QUERY_NAMES.get(market.market_slug, market.market)
        hit = lookup(session, query)
        time.sleep(1.1)
        rows.append({
            "mandi_id": market.market_slug,
            "amis_name": market.market,
            "query": query,
            "lat": round(float(hit["lat"]), 4) if hit else None,
            "lon": round(float(hit["lon"]), 4) if hit else None,
            "osm_name": hit.get("display_name") if hit else None,
            "osm_type": (hit.get("addresstype") or hit.get("type")) if hit else None,
            "source": "OpenStreetMap Nominatim",
        })
        print(f"{market.market_slug:18} {query:28} -> {rows[-1]['lat']}, {rows[-1]['lon']}  {(rows[-1]['osm_name'] or 'NOT FOUND')[:70]}", flush=True)
    table = pd.concat([existing, pd.DataFrame(rows)], ignore_index=True).sort_values("mandi_id")
    # Markets named after one of the app's districts must land near that district centroid.
    problems = []
    for name, (lat, lon) in DISTRICT_POINTS.items():
        row = table.loc[table["mandi_id"] == name.replace("-", "")]
        if not row.empty and pd.notna(row["lat"].iat[0]):
            off = ((row["lat"].iat[0] - lat) ** 2 + (row["lon"].iat[0] - lon) ** 2) ** 0.5 * 111
            if off > 30:
                problems.append(f"{name}: {off:.0f} km from the district centroid")
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    table.to_csv(OUTPUT, index=False)
    missing = table.loc[table["lat"].isna(), "mandi_id"].tolist()
    print(f"Wrote {OUTPUT}: {len(table)} markets, {len(missing)} not found {missing}")
    if problems:
        raise SystemExit("Check failed: " + "; ".join(problems))


if __name__ == "__main__":
    main()
