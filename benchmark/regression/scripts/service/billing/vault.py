import os

from cryptography.fernet import Fernet
from cryptography.hazmat.backends import default_backend
from cryptography.hazmat.primitives import hashes, padding as sym_padding, serialization
from cryptography.hazmat.primitives.asymmetric import ec, ed25519, padding, rsa
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM, ChaCha20Poly1305
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC


class Vault:
    CURVE = ec.SECP384R1()

    def __init__(self, key: bytes, bits: int = 3072):
        self._key = key
        self._bits = bits
        self._mode = modes.CBC(os.urandom(16))

    def seal(self, data: bytes) -> bytes:
        padder = sym_padding.PKCS7(128).padder()
        cipher = Cipher(algorithms.AES(self._key), self._mode, backend=default_backend())  # AK110
        enc = cipher.encryptor()
        return enc.update(padder.update(data) + padder.finalize()) + enc.finalize()

    def seal_block(self, block):
        algorithm = algorithms.TripleDES(self._key)
        return Cipher(algorithm, modes.ECB()).encryptor().update(block)  # AK111

    def seal_modern(self, data, nonce):
        return AESGCM(self._key).encrypt(nonce, data, None)  # AK112

    def stream(self, data, nonce):
        box = ChaCha20Poly1305(self._key)  # AK113
        return box.encrypt(nonce, data, b"")

    def new_rsa(self):
        return rsa.generate_private_key(  # AK114
            public_exponent=65537,
            key_size=self._bits,
        )

    def new_ec(self):
        return ec.generate_private_key(self.CURVE)  # AK115

    def exchange(self, peer):
        mine = X25519PrivateKey.generate()  # AK116
        shared = mine.exchange(peer)
        return HKDF(algorithm=hashes.SHA256(), length=32, salt=None, info=b"vault").derive(shared)  # AK117

    def derive(self, password, salt):
        kdf = PBKDF2HMAC(hashes.SHA1(), 32, salt, 1000)  # AK118
        return Fernet(kdf.derive(password))  # AK119


def sign(private_key: rsa.RSAPrivateKey, message: bytes) -> bytes:
    return private_key.sign(  # AK120
        message,
        padding.PSS(mgf=padding.MGF1(hashes.SHA256()), salt_length=padding.PSS.MAX_LENGTH),
        hashes.SHA256(),
    )


def verify_old(public_key, signature, message):
    public_key.verify(signature, message, padding.PKCS1v15(), hashes.SHA1())  # AK121


def sign_ec(key, message):
    return key.sign(message, ec.ECDSA(hashes.SHA384()))  # AK122


def wrap(public_key, data):
    oaep = padding.OAEP(mgf=padding.MGF1(algorithm=hashes.SHA1()), algorithm=hashes.SHA1(), label=None)
    return public_key.encrypt(data, oaep)  # AK123


def identity():
    return ed25519.Ed25519PrivateKey.generate()  # AK124
