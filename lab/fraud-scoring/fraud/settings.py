"""Settings of the scoring service. Algorithms are chosen here and used elsewhere."""

import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    fingerprint_hash: str = "sha1"
    token_algorithm: str = "ES256"
    model_key_bits: int = 3072


settings = Settings()

ARCHIVE_HASH = os.environ.get("ARCHIVE_HASH", "sha512")
