"""Environment-driven settings for the API service."""
from dataclasses import dataclass, field
import os
from pathlib import Path
import secrets

ROOT = Path(__file__).resolve().parents[1]


def _env_bool(name, default=False):
    return os.environ.get(name, str(default)).strip().casefold() in {"1", "true", "yes", "on"}


def _load_dotenv(path):
    """Read KEY=VALUE lines from a local .env without overriding the real environment."""
    if not path.is_file():
        return
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        os.environ.setdefault(key.strip(), value.strip().strip('"').strip("'"))


_load_dotenv(ROOT / ".env")


@dataclass(frozen=True)
class Settings:
    model_path: Path = Path(os.environ.get("KISAANMADAD_MODEL_PATH", ROOT / "artifacts" / "price_forecaster.joblib"))
    history_path: Path = Path(os.environ.get(
        "KISAANMADAD_HISTORY_CSV", ROOT / "data" / "processed" / "mandi_prices_2010_2026.csv"
    ))
    database_url: str = os.environ.get("KISAANMADAD_DATABASE_URL", f"sqlite:///{ROOT / 'kisaanmadad.db'}")
    # A random fallback keeps dev tokens working until restart; set a fixed secret in .env.
    jwt_secret: str = field(default_factory=lambda: os.environ.get("KISAANMADAD_JWT_SECRET") or secrets.token_urlsafe(48))
    access_token_minutes: int = int(os.environ.get("KISAANMADAD_ACCESS_TOKEN_MINUTES", 60))
    refresh_token_days: int = int(os.environ.get("KISAANMADAD_REFRESH_TOKEN_DAYS", 30))
    otp_ttl_seconds: int = int(os.environ.get("KISAANMADAD_OTP_TTL_SECONDS", 300))
    otp_resend_seconds: int = int(os.environ.get("KISAANMADAD_OTP_RESEND_SECONDS", 45))
    otp_max_attempts: int = int(os.environ.get("KISAANMADAD_OTP_MAX_ATTEMPTS", 5))
    otp_max_per_hour: int = int(os.environ.get("KISAANMADAD_OTP_MAX_PER_HOUR", 5))
    smtp_host: str | None = os.environ.get("KISAANMADAD_SMTP_HOST")
    smtp_port: int = int(os.environ.get("KISAANMADAD_SMTP_PORT", 587))
    smtp_username: str | None = os.environ.get("KISAANMADAD_SMTP_USERNAME")
    smtp_password: str | None = os.environ.get("KISAANMADAD_SMTP_PASSWORD")
    smtp_use_ssl: bool = _env_bool("KISAANMADAD_SMTP_SSL")
    mail_from: str | None = os.environ.get("KISAANMADAD_MAIL_FROM")
    # Daily AMIS refresh: re-download the current year, re-clean, reload, re-evaluate alerts.
    auto_refresh: bool = _env_bool("KISAANMADAD_AUTO_REFRESH", True)
    refresh_hours: float = float(os.environ.get("KISAANMADAD_REFRESH_HOURS", 24))
    # Demo mode: POST /auth/demo signs in to one demo account without an emailed code.
    # Off by default; never enable it on a server with real users.
    demo_mode: bool = _env_bool("KISAANMADAD_DEMO_MODE")
    demo_email: str = os.environ.get("KISAANMADAD_DEMO_EMAIL", "demo@kisaanmadad.app")


settings = Settings()
