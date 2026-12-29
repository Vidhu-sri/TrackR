"""Settings. The Sarvam key is read from the environment (or the repo-root .env) and never logged."""
import os
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent


def _load_env():
    path = ROOT / ".env"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                k, v = line.split("=", 1)
                os.environ.setdefault(k.strip(), v.strip())


_load_env()

SARVAM_API_KEY = os.environ.get("SARVAM_API_KEY", "")
DB_PATH = Path(os.environ.get("TRACKR_DB", str(ROOT / "backend" / "trackr.db")))
STATIC_DIR = ROOT / "backend" / "static"
SITE_DIR = ROOT / "backend" / "site"  # the launch page; not bundled into the Android app

# Waitlist emails need a disk that survives a redeploy. Railway sets RAILWAY_VOLUME_MOUNT_PATH once a volume is attached.
_volume = os.environ.get("RAILWAY_VOLUME_MOUNT_PATH", "")
WAITLIST_DB = Path(os.environ.get("TRACKR_WAITLIST_DB") or (f"{_volume}/waitlist.db" if _volume else ROOT / "backend" / "waitlist.db"))
_hosted = bool(os.environ.get("RAILWAY_ENVIRONMENT_NAME") or os.environ.get("RAILWAY_PROJECT_ID") or os.environ.get("RENDER"))
WAITLIST_SAFE = not _hosted or bool(_volume or os.environ.get("TRACKR_WAITLIST_DB"))
ADMIN_PASSWORD = os.environ.get("TRACKR_ADMIN_PASSWORD", "")
