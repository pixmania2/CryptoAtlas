"""Fingerprints of cards and devices, so that a score can be looked up without the card number."""

import hashlib
import hmac

from .settings import ARCHIVE_HASH, settings

HASHES = {"card": hashlib.sha256, "device": hashlib.md5}  # AK220


def fingerprint(value: str) -> str:
    return hashlib.new(settings.fingerprint_hash, value.encode()).hexdigest()  # AK221


def keyed(value: str, key: bytes, *, algorithm=hashlib.sha256) -> str:
    return hmac.new(key, value.encode(), algorithm).hexdigest()  # AK222


def archive_name(value: str) -> str:
    return hashlib.new(ARCHIVE_HASH, value.encode()).hexdigest()  # AK223


def pin_key(pin: str, salt: bytes) -> bytes:
    return hashlib.pbkdf2_hmac("sha256", pin.encode(), salt, 600_000)  # AK224


def customer_key(customer: str, key: bytes) -> str:
    return keyed(customer, key)


def old_customer_key(customer: str, key: bytes) -> str:
    return keyed(customer, key, algorithm=hashlib.sha1)
