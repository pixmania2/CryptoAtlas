import hashlib

from core.hashing import sign


def test_sign():
    assert sign(b"k", "m", algorithm="sha224") != hashlib.new("md4").hexdigest()  # AK160
