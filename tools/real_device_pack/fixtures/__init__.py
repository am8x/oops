"""Deterministic locally-controlled HTTP fixture server for real-device scenarios."""

from .server import (  # noqa: F401
    ENDPOINTS, MARKERS, FixtureServer, endpoint_for_path,
)
