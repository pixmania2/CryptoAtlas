import ssl
import subprocess
from base64 import b64encode

import requests
from Crypto.Cipher import AES, ARC4, DES, PKCS1_OAEP
from Crypto.Hash import SHA256, SHA as SHA1
from Crypto.PublicKey import RSA
from Crypto.Signature import pkcs1_15
from Crypto.Util.Padding import pad
from requests.adapters import HTTPAdapter

BLOCK_MODE = AES.MODE_ECB


def encrypt(key, text):
    cipher = AES.new(key, BLOCK_MODE)  # AK130
    return b64encode(cipher.encrypt(pad(text, AES.block_size)))


def encrypt_cbc(key, text, iv):
    return AES.new(key, AES.MODE_CBC, iv=iv).encrypt(text)  # AK131


def scramble(key, text, mode=DES.MODE_CBC):
    des = DES.new(key, mode, b"12345678")  # AK132
    return ARC4.new(key).encrypt(des.encrypt(text))  # AK133


def make(bits=1024):
    return RSA.generate(bits)  # AK134


def receipt(key, message):
    digest = SHA256.new(message)  # AK135
    return pkcs1_15.new(key).sign(digest)  # AK136


def tag(message):
    return SHA1.new(message).hexdigest()  # AK137


def seal(public, data):
    return PKCS1_OAEP.new(public).encrypt(data)  # AK138


class OldTls(HTTPAdapter):
    def init_poolmanager(self, *args, **kwargs):
        context = ssl.create_default_context()  # AK139
        context.minimum_version = ssl.TLSVersion.TLSv1  # AK140
        context.set_ciphers("AES256-SHA")  # AK141
        kwargs["ssl_context"] = context
        return super().init_poolmanager(*args, **kwargs)
