import hashlib

from fraud.fingerprints import keyed


def test_keyed_accepts_other_hashes():
    assert len(keyed("4111", b"key", algorithm=hashlib.sha384)) == 96
