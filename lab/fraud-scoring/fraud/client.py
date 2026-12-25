"""Talks to the ledger and to the card schemes."""

import ssl

import jwt

from .settings import settings


def service_token(private_key: str) -> str:
    return jwt.encode({"iss": "fraud-scoring"}, private_key, algorithm=settings.token_algorithm)  # AK232


def scheme_connection(old_scheme: bool) -> ssl.SSLContext:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)  # AK233
    context.minimum_version = ssl.TLSVersion.TLSv1_1 if old_scheme else ssl.TLSVersion.TLSv1_3  # AK234
    return context


def scheme_signature(configuration: dict, text: bytes) -> bytes:
    """The scheme says which hash it wants, so nobody can tell from the code."""
    import hashlib

    return hashlib.new(configuration["hash"], text).digest()  # AK235
