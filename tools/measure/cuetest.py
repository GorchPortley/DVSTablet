"""Round-trip test for the ANLZ cue parsing.

None of the public fixtures carry cue points, so the cue path cannot be
checked against real data. This builds PCOB and PCO2 sections byte-for-byte
from the published spec and reads them back with the same offsets the Kotlin
uses, which at least proves the implementation matches the specification it
was written from.
"""
import struct

BE = ">"


def pcpt(hot_cue, cue_type, time_ms, loop_ms):
    """One 56-byte plain cue entry."""
    e = b"PCPT"
    e += struct.pack(BE + "I", 12)          # len_header
    e += struct.pack(BE + "I", 56)          # len_entry
    e += struct.pack(BE + "I", hot_cue)     # 12
    e += struct.pack(BE + "I", 4)           # 16 status
    e += struct.pack(BE + "I", 0)           # 20
    e += struct.pack(BE + "H", 0)           # 24 order_first
    e += struct.pack(BE + "H", 0)           # 26 order_last
    e += bytes([cue_type])                  # 28 type
    e += b"\x00" * 3                        # 29..31
    e += struct.pack(BE + "I", time_ms)     # 32
    e += struct.pack(BE + "I", loop_ms)     # 36
    e += b"\x00" * 16                       # 40..55
    assert len(e) == 56, len(e)
    return e


def pcp2(hot_cue, cue_type, time_ms, loop_ms, comment):
    """One extended cue entry, with the comment at offset 44."""
    text = comment.encode("utf-16-be") + b"\x00\x00"
    e = b"PCP2"
    e += struct.pack(BE + "I", 12)          # len_header
    body_len = 44 + len(text)
    e += struct.pack(BE + "I", body_len)    # len_entry
    e += struct.pack(BE + "I", hot_cue)     # 12
    e += bytes([cue_type])                  # 16 type
    e += b"\x00" * 3                        # 17..19
    e += struct.pack(BE + "I", time_ms)     # 20
    e += struct.pack(BE + "I", loop_ms)     # 24
    e += bytes([3])                         # 28 color_id
    e += b"\x00" * 7                        # 29..35
    e += struct.pack(BE + "H", 1)           # 36 loop_numerator
    e += struct.pack(BE + "H", 4)           # 38 loop_denominator
    e += struct.pack(BE + "I", len(text))   # 40 len_comment
    e += text                               # 44..
    assert len(e) == body_len, (len(e), body_len)
    return e


def tag(fourcc, len_header, body):
    return fourcc + struct.pack(BE + "II", len_header, 12 + len(body)) + body


def build():
    plain = pcpt(1, 1, 15000, 0) + pcpt(2, 2, 30000, 34000) + pcpt(0, 1, 61500, 0)
    cob = struct.pack(BE + "I", 1) + b"\x00\x00" + struct.pack(BE + "H", 3) + \
        struct.pack(BE + "I", 3) + plain

    ext = pcp2(3, 1, 45250, 0, "Drop") + pcp2(4, 2, 90000, 94000, "Break loop")
    co2 = struct.pack(BE + "I", 1) + struct.pack(BE + "H", 2) + b"\x00\x00" + ext

    body = tag(b"PCOB", 24, cob) + tag(b"PCO2", 20, co2)
    return b"PMAI" + struct.pack(BE + "II", 28, 28 + len(body)) + b"\x00" * 16 + body


# ---- reader, mirroring RekordboxAnlz.kt exactly -------------------------
def u1(b, p): return b[p] if 0 <= p < len(b) else 0
def u2(b, p): return struct.unpack_from(BE + "H", b, p)[0] if p + 1 < len(b) else 0
def u4(b, p): return struct.unpack_from(BE + "I", b, p)[0] if p + 3 < len(b) else 0


def parse(b):
    cues = []
    pos = u4(b, 4)
    while pos + 12 <= len(b):
        fourcc, len_tag = u4(b, pos), u4(b, pos + 8)
        if len_tag < 12 or pos + len_tag > len(b):
            break
        if fourcc == 0x50434F42:            # PCOB
            n, p, i = u2(b, pos + 18), pos + 24, 0
            while i < n and p + 12 <= pos + len_tag:
                if u4(b, p) != 0x50435054:
                    break
                le = u4(b, p + 8)
                t = u1(b, p + 28)
                lt = u4(b, p + 36)
                cues.append(dict(kind="PCPT", hot=u4(b, p + 12), type=t,
                                 time=u4(b, p + 32) / 1000.0,
                                 loop=(lt / 1000.0 if t == 2 and lt > 0 else None),
                                 comment=""))
                p += le
                i += 1
        elif fourcc == 0x50434F32:          # PCO2
            n, p, i = u2(b, pos + 16), pos + 20, 0
            while i < n and p + 12 <= pos + len_tag:
                if u4(b, p) != 0x50435032:
                    break
                le = u4(b, p + 8)
                t = u1(b, p + 16)
                lt = u4(b, p + 24)
                comment = ""
                if le > 43:
                    lc = u4(b, p + 40)
                    if 0 < lc <= 4096 and p + 44 + lc <= len(b):
                        comment = b[p + 44:p + 44 + lc].decode("utf-16-be").strip("\x00 ")
                cues.append(dict(kind="PCP2", hot=u4(b, p + 12), type=t,
                                 time=u4(b, p + 20) / 1000.0,
                                 loop=(lt / 1000.0 if t == 2 and lt > 0 else None),
                                 comment=comment))
                p += le
                i += 1
        pos += len_tag
    return cues


EXPECTED = [
    dict(kind="PCPT", hot=1, type=1, time=15.0, loop=None, comment=""),
    dict(kind="PCPT", hot=2, type=2, time=30.0, loop=34.0, comment=""),
    dict(kind="PCPT", hot=0, type=1, time=61.5, loop=None, comment=""),
    dict(kind="PCP2", hot=3, type=1, time=45.25, loop=None, comment="Drop"),
    dict(kind="PCP2", hot=4, type=2, time=90.0, loop=94.0, comment="Break loop"),
]

if __name__ == "__main__":
    got = parse(build())
    ok = True
    for i, exp in enumerate(EXPECTED):
        actual = got[i] if i < len(got) else None
        match = actual == exp
        ok &= match
        print(("  ok   " if match else "  FAIL ") + str(actual))
        if not match:
            print("        expected " + str(exp))
    print(f"\n{len(got)} cues read, {'ALL MATCH' if ok and len(got) == len(EXPECTED) else 'MISMATCH'}")
