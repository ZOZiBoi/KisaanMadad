"""Test-wide environment, set before any test module imports kisaanmadad.config.

Settings are read once at import, so the temporary database and the disabled AMIS refresh must be
in place before the first import; otherwise tests would write into the development database.
"""
import os
import tempfile

os.environ["KISAANMADAD_DATABASE_URL"] = f"sqlite:///{tempfile.mkdtemp(prefix='kisaanmadad-test-')}/test.db"
os.environ["KISAANMADAD_JWT_SECRET"] = "test-secret-0123456789abcdef0123456789abcdef"
os.environ["KISAANMADAD_AUTO_REFRESH"] = "false"
