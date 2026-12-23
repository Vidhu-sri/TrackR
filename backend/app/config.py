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
