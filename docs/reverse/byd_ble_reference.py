"""BYD BLE digital-key protocol reference implementation (pure Python, no deps).

Scope: framing, session key derivation, AES-CMAC, auth frame and control frame.
It does NOT open a Bluetooth connection; the caller feeds bytes to/from a BLE
central (phone/gateway) that writes char 42590002-... and subscribes to 42590003-....

All byte strings are big-endian. Self-test:  python byd_ble_reference.py
"""

from __future__ import annotations

import hashlib
import sys

# ---------------------------------------------------------------- AES-128 (encrypt only)

def _gmul(a: int, b: int) -> int:
    p = 0
    for _ in range(8):
        if b & 1:
            p ^= a
        hi = a & 0x80
        a = (a << 1) & 0xFF
        if hi:
            a ^= 0x1B
        b >>= 1
    return p


def _gpow(a: int, n: int) -> int:
    r = 1
    while n:
        if n & 1:
            r = _gmul(r, a)
        a = _gmul(a, a)
        n >>= 1
    return r


def _rotl8(x: int, n: int) -> int:
    return ((x << n) | (x >> (8 - n))) & 0xFF


def _build_sbox() -> list[int]:
    box = [0] * 256
    for x in range(256):
        inv = _gpow(x, 254) if x else 0
        box[x] = inv ^ _rotl8(inv, 1) ^ _rotl8(inv, 2) ^ _rotl8(inv, 3) ^ _rotl8(inv, 4) ^ 0x63
    return box


SBOX = _build_sbox()
RCON = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36]


def _expand_key(key: bytes) -> list[bytes]:
    if len(key) != 16:
        raise ValueError("AES-128 key must be 16 bytes")
    w = [list(key[i * 4:i * 4 + 4]) for i in range(4)]
    for i in range(4, 44):
        t = list(w[i - 1])
        if i % 4 == 0:
            t = t[1:] + t[:1]
            t = [SBOX[b] for b in t]
            t[0] ^= RCON[i // 4 - 1]
        w.append([w[i - 4][j] ^ t[j] for j in range(4)])
    return [bytes(sum(w[r * 4:r * 4 + 4], [])) for r in range(11)]


def _add_round_key(s: list[int], rk: bytes) -> None:
    for i in range(16):
        s[i] ^= rk[i]


def _sub_bytes(s: list[int]) -> None:
    for i in range(16):
        s[i] = SBOX[s[i]]


def _shift_rows(s: list[int]) -> None:
    # state index = 4*col + row
    for r in range(1, 4):
        row = [s[4 * c + r] for c in range(4)]
        row = row[r:] + row[:r]
        for c in range(4):
            s[4 * c + r] = row[c]


def _mix_columns(s: list[int]) -> None:
    for c in range(4):
        a = s[4 * c:4 * c + 4]
        s[4 * c + 0] = _gmul(a[0], 2) ^ _gmul(a[1], 3) ^ a[2] ^ a[3]
        s[4 * c + 1] = a[0] ^ _gmul(a[1], 2) ^ _gmul(a[2], 3) ^ a[3]
        s[4 * c + 2] = a[0] ^ a[1] ^ _gmul(a[2], 2) ^ _gmul(a[3], 3)
        s[4 * c + 3] = _gmul(a[0], 3) ^ a[1] ^ a[2] ^ _gmul(a[3], 2)


def aes128_encrypt_block(key: bytes, block: bytes) -> bytes:
    if len(block) != 16:
        raise ValueError("block must be 16 bytes")
    rk = _expand_key(key)
    s = list(block)
    _add_round_key(s, rk[0])
    for rnd in range(1, 10):
        _sub_bytes(s)
        _shift_rows(s)
        _mix_columns(s)
        _add_round_key(s, rk[rnd])
    _sub_bytes(s)
    _shift_rows(s)
    _add_round_key(s, rk[10])
    return bytes(s)


# ---------------------------------------------------------------- AES-128 decrypt (for 5BB5 inbound frames)

INV_SBOX = [0] * 256
for _i, _v in enumerate(SBOX):
    INV_SBOX[_v] = _i


def _inv_sub_bytes(s: list[int]) -> None:
    for i in range(16):
        s[i] = INV_SBOX[s[i]]


def _inv_shift_rows(s: list[int]) -> None:
    for r in range(1, 4):
        row = [s[4 * c + r] for c in range(4)]
        row = row[-r:] + row[:-r]
        for c in range(4):
            s[4 * c + r] = row[c]


def _inv_mix_columns(s: list[int]) -> None:
    for c in range(4):
        a = s[4 * c:4 * c + 4]
        s[4 * c + 0] = _gmul(a[0], 14) ^ _gmul(a[1], 11) ^ _gmul(a[2], 13) ^ _gmul(a[3], 9)
        s[4 * c + 1] = _gmul(a[0], 9) ^ _gmul(a[1], 14) ^ _gmul(a[2], 11) ^ _gmul(a[3], 13)
        s[4 * c + 2] = _gmul(a[0], 13) ^ _gmul(a[1], 9) ^ _gmul(a[2], 14) ^ _gmul(a[3], 11)
        s[4 * c + 3] = _gmul(a[0], 11) ^ _gmul(a[1], 13) ^ _gmul(a[2], 9) ^ _gmul(a[3], 14)


def aes128_decrypt_block(key: bytes, block: bytes) -> bytes:
    if len(block) != 16:
        raise ValueError("block must be 16 bytes")
    rk = _expand_key(key)
    s = list(block)
    _add_round_key(s, rk[10])
    for rnd in range(9, 0, -1):
        _inv_shift_rows(s)
        _inv_sub_bytes(s)
        _add_round_key(s, rk[rnd])
        _inv_mix_columns(s)
    _inv_shift_rows(s)
    _inv_sub_bytes(s)
    _add_round_key(s, rk[0])
    return bytes(s)


# ---------------------------------------------------------------- AES-CMAC (single block, RFC 4493)

def _xor16(a: bytes, b: bytes) -> bytes:
    return bytes(x ^ y for x, y in zip(a, b))


def _dbl(block: bytes) -> bytes:
    out = bytearray(16)
    carry = 0
    for i in range(15, -1, -1):
        out[i] = ((block[i] << 1) & 0xFF) | carry
        carry = (block[i] >> 7) & 1
    if block[0] & 0x80:
        out[15] ^= 0x87
    return bytes(out)


def aes_cmac(key: bytes, msg: bytes) -> bytes:
    """Full 16-byte AES-CMAC (supports multi-block for completeness)."""
    l = aes128_encrypt_block(key, b"\x00" * 16)
    k1 = _dbl(l)
    k2 = _dbl(k1)
    if msg and len(msg) % 16 == 0:
        n = len(msg) // 16
        last = _xor16(msg[-16:], k1)
        prefix = msg[:-16]
    else:
        n = len(msg) // 16 + 1
        tail = msg[(n - 1) * 16:]
        padded = tail + b"\x80" + b"\x00" * (15 - len(tail))
        last = _xor16(padded, k2)
        prefix = msg[:(n - 1) * 16]
    x = b"\x00" * 16
    for i in range(n - 1):
        x = aes128_encrypt_block(key, _xor16(x, prefix[i * 16:(i + 1) * 16]))
    return aes128_encrypt_block(key, _xor16(x, last))


def cmac4(key: bytes, msg: bytes) -> bytes:
    return aes_cmac(key, msg)[:4]


# ---------------------------------------------------------------- CRC8

def crc8(data: bytes, init: int = 0) -> int:
    """poly 0x07, no reflection, init 0x00, no final xor."""
    crc = init & 0xFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


# ---------------------------------------------------------------- frames

MAGIC_FIXED = b"\xA5\x5A"
MAGIC_VAR_ENCRYPTED = b"\x5B\xB5"
MAGIC_VAR_PLAIN = b"\xC5\x5C"
TAIL = b"\xF5\xFA"

TYPE_APP_RND = 0xD6
TYPE_AUTH_OR_CTRL = 0x5B  # first byte of the 0x5BB5 variable frame

FIXED_FRAME_LEN = 20
FIXED_PAYLOAD_LEN = 14
ENC_FRAME_LEN = 20
CTRL_UNLOCK_FOUR_DOORS = 0x05
CTRL_LOCK = 0x07


def build_fixed_frame(type_code: int, payload: bytes, seq: int | None = None) -> bytes:
    """seq=None leaves bytes 4..5 untouched (used by the APP_RND frame)."""
    if len(payload) > FIXED_PAYLOAD_LEN:
        raise ValueError("payload must be <= 14 bytes")
    body = bytearray(17)
    body[0:2] = MAGIC_FIXED
    body[2] = type_code & 0xFF
    body[3:3 + len(payload)] = payload
    if seq is not None:
        body[4] = (seq >> 8) & 0xFF
        body[5] = seq & 0xFF
    # CRC8 covers bytes 0..16 inclusive (magic + type + 14-byte payload)
    frame = bytes(body) + bytes([crc8(body)]) + TAIL
    return frame


def build_variable_frame(magic: bytes, type_code: int, payload: bytes) -> bytes:
    if magic not in (MAGIC_VAR_ENCRYPTED, MAGIC_VAR_PLAIN):
        raise ValueError("magic must be 5BB5 or C55C")
    if len(payload) > 251:
        raise ValueError("payload too long")
    body = magic + bytes([type_code & 0xFF, len(payload)]) + payload
    return body + bytes([crc8(body)]) + TAIL


def parse_frame(data: bytes) -> dict:
    if len(data) < 7:
        return {"valid": False, "reason": "short"}
    magic = data[0:2]
    if magic == MAGIC_FIXED:
        if len(data) < 20:
            return {"valid": False, "reason": "short_fixed"}
        if data[18:20] != TAIL:
            return {"valid": False, "reason": "tail"}
        ok = crc8(data[0:17]) == data[17]
        return {
            "valid": ok,
            "variable": False,
            "type": data[2],
            "payload": data[3:17],
            "seq": (data[4] << 8) | data[5],
            "crc_ok": ok,
        }
    if magic in (MAGIC_VAR_ENCRYPTED, MAGIC_VAR_PLAIN):
        if magic == MAGIC_VAR_ENCRYPTED:
            # 5BB5 auth/control frame: 5B B5 | 16B ciphertext | F5 FA  (no type/len/CRC)
            if len(data) != ENC_FRAME_LEN or data[18:20] != TAIL:
                return {"valid": False, "reason": "encrypted_layout"}
            return {
                "valid": True,
                "variable": True,
                "encrypted": True,
                "ciphertext": data[2:18],
                "tail_ok": True,
            }
        ln = data[3]
        if len(data) < ln + 7:
            return {"valid": False, "reason": "length"}
        if data[ln + 5:ln + 7] != TAIL:
            return {"valid": False, "reason": "tail"}
        ok = crc8(data[0:ln + 4]) == data[ln + 4]
        return {
            "valid": ok,
            "variable": True,
            "type": data[2],
            "payload": data[4:4 + ln],
            "crc_ok": ok,
        }
    return {"valid": False, "reason": "magic"}


def parse_encrypted_frame(data: bytes, ks: bytes, kc: bytes,
                          car_rnd: bytes, app_rnd: bytes) -> dict | None:
    """Decrypt a 5BB5 inbound frame and verify its truncated CMAC.

    Wire form: 5B B5 | AES-ECB(Ks, P16 XOR (carRnd||appRnd)) | F5 FA
    so recovery is: P16 = AES_dec(Ks, C16) XOR (carRnd||appRnd).
    """
    if len(data) != ENC_FRAME_LEN or data[0:2] != MAGIC_VAR_ENCRYPTED or data[18:20] != TAIL:
        return None
    p16 = _xor16(aes128_decrypt_block(ks, data[2:18]), car_rnd + app_rnd)
    data12, mac4 = p16[:12], p16[12:]
    return {
        "data12": data12,
        "code": data12[0],
        "cmac_ok": cmac4(kc, data12) == mac4,
    }


# ---------------------------------------------------------------- session

def derive_keys(dk: bytes, car_rnd: bytes, app_rnd: bytes) -> tuple[bytes, bytes]:
    """K = SHA-256(DK || carRnd || appRnd); returns (session_key, cmac_key)."""
    if len(dk) != 16 or len(car_rnd) != 8 or len(app_rnd) != 8:
        raise ValueError("dk=16B, car_rnd=8B, app_rnd=8B")
    k = hashlib.sha256(dk + car_rnd + app_rnd).digest()
    return k[:16], k[16:]


def build_app_rnd_frame(app_rnd: bytes, key_number: int = 0) -> bytes:
    if len(app_rnd) != 8:
        raise ValueError("app_rnd must be 8 bytes")
    payload = app_rnd + bytes([key_number & 0xFF]) + b"\xFF" * 5
    return build_fixed_frame(TYPE_APP_RND, payload, seq=None)


def build_auth_frame(dk: bytes, car_rnd: bytes, app_rnd: bytes) -> bytes:
    ks, kc = derive_keys(dk, car_rnd, app_rnd)
    data12 = b"\xD8" + b"\xFF" * 11
    data16 = data12 + cmac4(kc, data12)
    plain = _xor16(data16, car_rnd + app_rnd)
    return MAGIC_VAR_ENCRYPTED + aes128_encrypt_block(ks, plain) + TAIL


def build_ctrl_frame(dk: bytes, car_rnd: bytes, app_rnd: bytes, cmd: int, seq: int) -> bytes:
    ks, kc = derive_keys(dk, car_rnd, app_rnd)
    data12 = bytes([0xE5, cmd & 0xFF, (seq >> 8) & 0xFF, seq & 0xFF]) + b"\xFF" * 8
    data16 = data12 + cmac4(kc, data12)
    plain = _xor16(data16, car_rnd + app_rnd)
    return MAGIC_VAR_ENCRYPTED + aes128_encrypt_block(ks, plain) + TAIL


# ---------------------------------------------------------------- self-test

def _selftest() -> int:
    fails = 0

    def check(name, got, want):
        nonlocal fails
        if got != want:
            fails += 1
            print(f"FAIL {name}\n  got  {got.hex() if isinstance(got, bytes) else got}"
                  f"\n  want {want.hex() if isinstance(want, bytes) else want}")
        else:
            print(f"ok   {name}")

    # FIPS-197 C.1
    check("AES-128 FIPS-197", aes128_encrypt_block(
        bytes.fromhex("000102030405060708090a0b0c0d0e0f"),
        bytes.fromhex("00112233445566778899aabbccddeeff")),
        bytes.fromhex("69c4e0d86a7b0430d8cdb78070b4c55a"))

    # RFC 4493 example 2 (16-byte message)
    check("AES-CMAC RFC4493", aes_cmac(
        bytes.fromhex("2b7e151628aed2a6abf7158809cf4f3c"),
        bytes.fromhex("6bc1bee22e409f96e93d7e117393172a")),
        bytes.fromhex("070a16b46b4d4144f79bdd9dd04a287c"))

    # CRC8/0x07 of "123456789"
    check("CRC8 poly07", crc8(b"123456789"), 0xF4)

    dk = bytes.fromhex("00112233445566778899aabbccddeeff")
    app_rnd = bytes.fromhex("0001020304050607")
    car_rnd = bytes.fromhex("1011121314151617")

    ks, kc = derive_keys(dk, car_rnd, app_rnd)
    print("     sessionKey =", ks.hex())
    print("     cmacKey    =", kc.hex())

    rnd_frame = build_app_rnd_frame(app_rnd, 0)
    print("     APP_RND    =", rnd_frame.hex())
    auth = build_auth_frame(dk, car_rnd, app_rnd)
    print("     AUTH       =", auth.hex())
    unlock = build_ctrl_frame(dk, car_rnd, app_rnd, CTRL_UNLOCK_FOUR_DOORS, 1)
    print("     UNLOCK(1)  =", unlock.hex())
    lock = build_ctrl_frame(dk, car_rnd, app_rnd, CTRL_LOCK, 2)
    print("     LOCK(2)    =", lock.hex())

    check("rnd frame len", len(rnd_frame), 20)
    check("auth frame len", len(auth), 20)
    check("auth magic", auth[0:2], b"\x5b\xb5")
    check("auth tail", auth[18:20], b"\xf5\xfa")

    parsed = parse_frame(rnd_frame)
    check("parse rnd type", parsed["type"], TYPE_APP_RND)
    check("parse rnd payload", parsed["payload"][0:8], app_rnd)

    # 5BB5 inbound path: no CRC, decrypt + CMAC verify
    k_block = bytes.fromhex("00112233445566778899aabbccddeeff")
    check("AES decrypt roundtrip", aes128_decrypt_block(
        k_block, aes128_encrypt_block(k_block, b"0123456789abcdef")), b"0123456789abcdef")

    enc = parse_frame(auth)
    check("5BB5 layout (no crc)", enc.get("encrypted"), True)

    back = parse_encrypted_frame(auth, ks, kc, car_rnd, app_rnd)
    check("5BB5 auth cmac", back["cmac_ok"], True)
    check("5BB5 auth code", back["code"], 0xD8)

    ctrl = parse_encrypted_frame(unlock, ks, kc, car_rnd, app_rnd)
    check("5BB5 ctrl cmac", ctrl["cmac_ok"], True)
    check("5BB5 ctrl cmd", ctrl["data12"][1], CTRL_UNLOCK_FOUR_DOORS)
    check("5BB5 ctrl seq", (ctrl["data12"][2] << 8) | ctrl["data12"][3], 1)

    bad = bytearray(unlock)
    bad[5] ^= 0x01
    check("5BB5 tamper rejected", parse_encrypted_frame(bytes(bad), ks, kc, car_rnd, app_rnd)["cmac_ok"], False)

    print("\nSELFTEST", "FAILED" if fails else "PASSED")
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(_selftest())
