import os
from datetime import datetime, timedelta

import jwt
from passlib.context import CryptContext
from passlib.hash import md5_crypt

from core import checksum, Digest
from service_settings import settings

ALGORITHM = os.getenv("JWT_ALGORITHM", "HS384")
pwd = CryptContext(schemes=["bcrypt", "sha256_crypt"], deprecated="auto")  # AK150


def create(subject: str, expires: timedelta | None = None) -> str:
    claims = {"sub": subject, "exp": datetime.utcnow() + (expires or timedelta(minutes=5))}
    return jwt.encode(claims, settings.SECRET_KEY, algorithm=ALGORITHM)  # AK151


def read(token: str):
    return jwt.decode(token, settings.PUBLIC_KEY, algorithms=[settings.ALGORITHM])  # AK152


def old(password):
    return md5_crypt.hash(password)  # AK153


def stamp(data):
    return checksum(data), checksum(data, Digest.FAST), checksum(data, digest=Digest.LONG)
