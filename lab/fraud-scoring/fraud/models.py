"""Scoring models are signed by the team that trains them and sealed on disk."""

from cryptography.fernet import Fernet
from cryptography.hazmat.primitives import hashes, padding as blocks
from cryptography.hazmat.primitives.asymmetric import padding, rsa, x25519
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from .settings import settings


class ModelSigner:
    def __init__(self) -> None:
        self._key = rsa.generate_private_key(public_exponent=65537, key_size=settings.model_key_bits)  # AK225

    def sign(self, model: bytes) -> bytes:
        pss = padding.PSS(mgf=padding.MGF1(hashes.SHA256()), salt_length=padding.PSS.MAX_LENGTH)
        return self._key.sign(model, pss, hashes.SHA256())  # AK226

    def check(self, model: bytes, signature: bytes) -> None:
        self._key.public_key().verify(signature, model, padding.PKCS1v15(), hashes.SHA1())  # AK227


def seal(model: bytes, key: bytes, nonce: bytes) -> bytes:
    return AESGCM(key).encrypt(nonce, model, None)  # AK228


def open_old(sealed: bytes, key: bytes) -> bytes:
    """Models from the first version were sealed block by block."""
    decryptor = Cipher(algorithms.AES(key), modes.ECB()).decryptor()  # AK229
    unpadder = blocks.PKCS7(128).unpadder()
    return unpadder.update(decryptor.update(sealed) + decryptor.finalize()) + unpadder.finalize()


def seal_notes(notes: bytes, key: bytes) -> bytes:
    return Fernet(key).encrypt(notes)  # AK230


def agree(peer: x25519.X25519PublicKey) -> bytes:
    mine = x25519.X25519PrivateKey.generate()  # AK231
    return mine.exchange(peer)
