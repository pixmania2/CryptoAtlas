"""Hash helpers."""
from __future__ import annotations

import hashlib
import hmac
from enum import Enum
from hashlib import sha256 as _sha256


class Digest(str, Enum):
    FAST = "md5"
    SAFE = "sha256"
    LONG = "sha3_512"


def checksum(data: bytes, digest: Digest = Digest.SAFE) -> str:
    h = hashlib.new(digest.value)  # AK100
    h.update(data)
    return h.hexdigest()


def file_id(path: str) -> str:
    with open(path, "rb") as f:
        return hashlib.md5(f.read(), usedforsecurity=False).hexdigest()  # AK101


def token(data: bytes) -> str:
    return _sha256(data).hexdigest()  # AK102


def sign(secret: bytes, message: str, *, algorithm: str = "sha1") -> str:
    mac = hmac.new(secret, message.encode(), algorithm)  # AK103
    return mac.hexdigest()


def sign_v2(secret, message):
    return hmac.new(secret, msg=message, digestmod=hashlib.sha512).hexdigest()  # AK104


HASHES = {
    "v1": hashlib.sha1,  # AK105
    "v2": hashlib.sha384,  # AK106
}


def versioned(version, data):
    return HASHES[version](data).digest()
