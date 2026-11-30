"""Faithful port of RekordboxPdb.kt / RekordboxAnlz.kt, run against a real
rekordbox export so the offsets are checked against genuine data rather than
against my own assumptions. Any mistake shows up immediately as garbage
titles or absurd tempos.
"""
import os, sys, struct

T_TRACKS, T_GENRES, T_ARTISTS, T_ALBUMS, T_KEYS = 0, 1, 2, 3, 5
HEADER_LEN, GROUP_LEN = 0x28, 0x24


def u1(b, p): return b[p] if 0 <= p < len(b) else 0
def u2(b, p): return struct.unpack_from("<H", b, p)[0] if 0 <= p and p + 1 < len(b) else 0
def u4(b, p): return struct.unpack_from("<I", b, p)[0] if 0 <= p and p + 3 < len(b) else 0


def read_string(b, pos):
    if pos < 0 or pos >= len(b):
        return ""
    kind = u1(b, pos)
    if kind in (0x40, 0x90):
        ln = u2(b, pos + 1)
        n = ln - 4
        if n <= 0 or pos + 4 + n > len(b):
            return ""
        enc = "utf-16-le" if kind == 0x90 else "ascii"
        return b[pos + 4:pos + 4 + n].decode(enc, "replace").rstrip(" ")
    if kind & 1:
        n = (kind >> 1) - 1
        if n <= 0 or pos + 1 + n > len(b):
            return ""
        return b[pos + 1:pos + 1 + n].decode("ascii", "replace").rstrip(" ")
    return ""


def for_each_row(b, len_page, first_page, last_page):
    index, seen = first_page, set()
    while index > 0 and index not in seen:
        seen.add(index)
        ps = index * len_page
        if ps < 0 or ps + len_page > len(b):
            return
        next_page = u4(b, ps + 0x0c)
        page_flags = u1(b, ps + 0x1b)
        if (page_flags & 0x40) == 0:
            packed = u1(b, ps + 0x18) | (u1(b, ps + 0x19) << 8) | (u1(b, ps + 0x1a) << 16)
            num_row_offsets = packed & 0x1fff
            if num_row_offsets > 0:
                heap = ps + HEADER_LEN
                groups = (num_row_offsets - 1) // 16 + 1
                for g in range(groups):
                    base = ps + len_page - g * GROUP_LEN
                    present = u2(b, base - 4)
                    for i in range(16):
                        ri = g * 16 + i
                        if ri >= num_row_offsets:
                            break
                        if not ((present >> i) & 1):
                            continue
                        rb = heap + u2(b, base - 6 - 2 * i)
                        if 0 <= rb < len(b):
                            yield rb
        if index == last_page:
            return
        index = next_page


def simple_names(b, lp, tables, t, name_ofs):
    out = {}
    if t not in tables:
        return out
    for row in for_each_row(b, lp, *tables[t]):
        out[u4(b, row)] = read_string(b, row + name_ofs)
    return out


def shifted_names(b, lp, tables, t, id_ofs, near, far):
    out = {}
    if t not in tables:
        return out
    for row in for_each_row(b, lp, *tables[t]):
        sub = u2(b, row)
        ofs = u2(b, row + far) if (sub & 0x04) == 0x04 else u1(b, row + near)
        out[u4(b, row + id_ofs)] = read_string(b, row + ofs)
    return out


def parse(b):
    len_page, num_tables = u4(b, 4), u4(b, 8)
    tables = {}
    for i in range(num_tables):
        p = 0x1c + i * 16
        if p + 16 > len(b):
            break
        tables[u4(b, p)] = (u4(b, p + 8), u4(b, p + 12))
    print(f"len_page={len_page} num_tables={num_tables} types={sorted(tables)}")

    genres = simple_names(b, len_page, tables, T_GENRES, 4)
    keys = simple_names(b, len_page, tables, T_KEYS, 8)
    artists = shifted_names(b, len_page, tables, T_ARTISTS, 4, 0x09, 0x0a)
    albums = shifted_names(b, len_page, tables, T_ALBUMS, 0x10, 0x15, 0x16)
    print(f"artists={len(artists)} albums={len(albums)} genres={len(genres)} keys={len(keys)}")
    print("  sample artists:", list(artists.values())[:5])
    print("  sample albums :", list(albums.values())[:5])
    print("  sample keys   :", list(keys.values())[:8])

    out = []
    if T_TRACKS not in tables:
        return out
    for row in for_each_row(b, len_page, *tables[T_TRACKS]):
        def st(i):
            return read_string(b, row + u2(b, row + 0x5e + i * 2))
        title, path = st(17), st(20)
        if title or path:
            out.append(dict(
                id=u4(b, row + 0x48), title=title,
                artist=artists.get(u4(b, row + 0x44), ""),
                album=albums.get(u4(b, row + 0x40), ""),
                genre=genres.get(u4(b, row + 0x3c), ""),
                key=keys.get(u4(b, row + 0x20), ""),
                bpm=u4(b, row + 0x38) / 100.0,
                duration=u2(b, row + 0x54),
                rate=u4(b, row + 0x08),
                path=path, analyze=st(14),
            ))
    return out


# ---------------------------------------------------------------- ANLZ (BE)
def b2(b, p): return struct.unpack_from(">H", b, p)[0] if p + 1 < len(b) else 0
def b4(b, p): return struct.unpack_from(">I", b, p)[0] if p + 3 < len(b) else 0


def parse_anlz(b):
    beats, cues = [], []
    if len(b) < 12 or b4(b, 0) != 0x504D4149:
        return beats, cues
    pos = b4(b, 4)
    while pos + 12 <= len(b):
        fourcc, len_tag = b4(b, pos), b4(b, pos + 8)
        if len_tag < 12 or pos + len_tag > len(b):
            break
        if fourcc == 0x5051545A:            # PQTZ
            n = b4(b, pos + 20)
            p, i = pos + 24, 0
            while i < n and p + 8 <= pos + len_tag:
                beats.append((b2(b, p), b2(b, p + 2) / 100.0, b4(b, p + 4) / 1000.0))
                p += 8; i += 1
        elif fourcc == 0x50434F42:          # PCOB
            n = b2(b, pos + 18)
            p, i = pos + 24, 0
            while i < n and p + 12 <= pos + len_tag:
                if b4(b, p) != 0x50435054:
                    break
                le = b4(b, p + 8)
                if le < 12:
                    break
                cues.append(("PCPT", b4(b, p + 12), u1(b, p + 28),
                             b4(b, p + 32) / 1000.0, b4(b, p + 36) / 1000.0))
                p += le; i += 1
        elif fourcc == 0x50434F32:          # PCO2
            n = b2(b, pos + 16)
            p, i = pos + 20, 0
            while i < n and p + 12 <= pos + len_tag:
                if b4(b, p) != 0x50435032:
                    break
                le = b4(b, p + 8)
                if le < 12:
                    break
                comment = ""
                if le > 43:
                    lc = b4(b, p + 40)
                    if 0 < lc <= 4096 and p + 44 + lc <= len(b):
                        comment = b[p + 44:p + 44 + lc].decode("utf-16-be", "replace").rstrip("\x00 ")
                cues.append(("PCP2", b4(b, p + 12), u1(b, p + 16),
                             b4(b, p + 20) / 1000.0, comment))
                p += le; i += 1
        pos += len_tag
    return beats, cues


if __name__ == "__main__":
    # usage: pdbcheck.py <path to export.pdb>; ANLZ files are looked for beside it.
    if len(sys.argv) != 2:
        sys.exit("usage: python tools/measure/pdbcheck.py <path to export.pdb>")
    pdb_path = sys.argv[1]
    data = open(pdb_path, "rb").read()
    tracks = parse(data)
    print(f"\n=== {len(tracks)} tracks ===")
    for t in tracks[:12]:
        print(f"  [{t['id']:5d}] {t['bpm']:6.2f} bpm  {t['duration']:4d}s  "
              f"{t['rate']:6d}Hz  {t['key']:>4s}  {t['title'][:38]:38s} | "
              f"{t['artist'][:20]:20s} | {t['path'][:44]}")
        if t['analyze']:
            print(f"          anlz: {t['analyze']}")

    anlz_dir = os.path.dirname(os.path.abspath(pdb_path))
    for f in (os.path.join(anlz_dir, "ANLZ0000.DAT"), os.path.join(anlz_dir, "ANLZ0000.EXT")):
        try:
            beats, cues = parse_anlz(open(f, "rb").read())
        except FileNotFoundError:
            continue
        print(f"\n=== {f}: {len(beats)} beats, {len(cues)} cues ===")
        for x in beats[:6]:
            print(f"  beat {x[0]}  {x[1]:.2f} bpm  @{x[2]:.3f}s")
        for c in cues[:10]:
            print("  cue", c)
