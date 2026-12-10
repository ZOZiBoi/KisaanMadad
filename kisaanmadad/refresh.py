"""Scheduled refresh of the AMIS price archive while the API runs.

Every `settings.refresh_hours` (and once at start-up if the archive is more than a day old) the
job downloads the current year's AMIS exports for grains and vegetables, re-runs the cleaner,
loads a fresh PriceStore, swaps it in, and evaluates price alerts against the new reports. The
running store keeps serving until the new one is ready; a failed refresh leaves it in place.
"""
from datetime import datetime, timezone
import logging
import subprocess
import sys
import threading

import pandas as pd

from .config import ROOT, settings

log = logging.getLogger("kisaanmadad.refresh")
RAW = ROOT / "data" / "raw" / "amis"
SCRIPTS = ROOT / "scripts"


def _run(*args):
    subprocess.run([sys.executable, *map(str, args)], cwd=ROOT, check=True, capture_output=True, text=True, timeout=1800)


def prune_snapshots(year):
    """Keep only the newest export per scope for `year`; the cleaner reads only the newest anyway."""
    for prefix in ("amis_punjab_prices", "amis_punjab_vegetables"):
        files = sorted(RAW.glob(f"{prefix}_{year}_*.csv"))
        for old in files[:-1]:
            old.unlink()


def refresh_once(app):
    """One download-clean-reload cycle. Returns the new data end date."""
    from . import planning, prices

    year = datetime.now(timezone.utc).year
    started = datetime.now(timezone.utc)
    app.state.refresh = {**getattr(app.state, "refresh", {}), "running": True}
    try:
        _run(SCRIPTS / "fetch_amis_history.py", "--start-year", year, "--end-year", year)
        _run(SCRIPTS / "fetch_amis_history.py", "--scope", "vegetables", "--start-year", year, "--end-year", year)
        _run(SCRIPTS / "clean_amis_history.py")
        prune_snapshots(year)
        store = prices.PriceStore(settings.model_path, settings.history_path)
        store.refresh_weather()
        store.warm()
        app.state.store = store
        planning.evaluate_all(store)
        app.state.refresh = {"running": False, "last_success": started.isoformat(timespec="seconds"),
                             "data_as_of": str(store.data_end.date())}
        log.info("AMIS refresh done: data through %s", store.data_end.date())
        return store.data_end
    except Exception as error:
        detail = getattr(error, "stderr", "") or str(error)
        log.error("AMIS refresh failed; still serving the previous data: %s", detail[-500:])
        app.state.refresh = {**app.state.refresh, "running": False, "last_error": started.isoformat(timespec="seconds")}
        return None


def start(app):
    """Start the background refresh loop (daemon thread) unless disabled."""
    if not settings.auto_refresh or settings.refresh_hours <= 0:
        log.info("Automatic AMIS refresh disabled")
        return None
    stop = threading.Event()

    def loop():
        store = app.state.store
        stale = store is None or store.data_end < pd.Timestamp(datetime.now(timezone.utc).date()) - pd.Timedelta(days=1)
        if not stale:
            stop.wait(settings.refresh_hours * 3600)
        while not stop.is_set():
            refresh_once(app)
            stop.wait(settings.refresh_hours * 3600)

    threading.Thread(target=loop, name="amis-refresh", daemon=True).start()
    return stop
