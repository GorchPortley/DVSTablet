#!/usr/bin/env python3
"""Minimal HPROF reader for leak hunting (T-085).

Takes standard hprof files (run Android dumps through `hprof-conv` first).

  python tools/hprof_hist.py a.hprof [b.hprof] [--live] class histogram (diff if two);
                                                        --live counts only reachable objects
  python tools/hprof_hist.py b.hprof --refs <Class>     who references instances of <Class>
  python tools/hprof_hist.py b.hprof --path <Class>     a GC-root path to one such instance

Only the "app" heap is counted (zygote/image heaps are shared, constant).
Class names are the obfuscated ones in a release build; use a debug build.
"""
import struct
import sys
from collections import defaultdict

BASIC = {2: 0, 4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}
PRIM_NAME = {4: "boolean[]", 5: "char[]", 6: "float[]", 7: "double[]", 8: "byte[]",
             9: "short[]", 10: "int[]", 11: "long[]"}


class Heap:
    def __init__(self, path, keep_refs=False):
        self.strings = {}
        self.class_name = {}      # class id -> name
        self.class_super = {}
        self.class_fields = {}    # class id -> [(name, type)]
        self.class_statics = {}   # class id -> [(name, value-if-object)]
        self.inst_size = {}
        self.hist = defaultdict(lambda: [0, 0])   # name -> [count, bytes]
        self.obj_class = {}       # id -> class id (instances), or name str for arrays
        self.instances = {}       # id -> raw field bytes (only if keep_refs)
        self.obj_arrays = {}      # id -> list of ids (only if keep_refs)
        self.roots = {}           # id -> root kind
        self.prim_size = {}       # id -> bytes of a primitive array (only if keep_refs)
        self.keep_refs = keep_refs
        with open(path, "rb") as f:
            self.data = f.read()
        self._parse()

    def _id(self, off):
        return struct.unpack_from(self.idfmt, self.data, off)[0]

    def _parse(self):
        d = self.data
        nul = d.index(b"\0")
        self.idsize = struct.unpack_from(">I", d, nul + 1)[0]
        self.idfmt = ">I" if self.idsize == 4 else ">Q"
        off = nul + 1 + 4 + 8
        n = len(d)
        while off < n:
            tag = d[off]
            length = struct.unpack_from(">I", d, off + 5)[0]
            body = off + 9
            if tag == 0x01:
                sid = self._id(body)
                self.strings[sid] = d[body + self.idsize: body + length].decode("utf-8", "replace")
            elif tag == 0x02:
                cid = self._id(body + 4)
                nid = self._id(body + 8 + self.idsize)
                self.class_name[cid] = self.strings.get(nid, "?").replace("/", ".")
            elif tag in (0x0C, 0x1C):
                self._heap(body, body + length)
            off = body + length

    def _heap(self, off, end):
        d, I = self.data, self.idsize
        heap = "app"
        while off < end:
            t = d[off]; off += 1
            if t == 0xFF or t in (0x05, 0x07, 0x89, 0x8A, 0x8B, 0x8C, 0x8D, 0x90):
                self.roots.setdefault(self._id(off), "root%02x" % t); off += I
            elif t == 0x01:
                self.roots.setdefault(self._id(off), "jni-global"); off += 2 * I
            elif t in (0x02, 0x03, 0x8E):
                self.roots.setdefault(self._id(off), "frame%02x" % t); off += I + 8
            elif t in (0x04, 0x06):
                self.roots.setdefault(self._id(off), "root%02x" % t); off += I + 4
            elif t == 0x08:
                self.roots.setdefault(self._id(off), "thread"); off += I + 8
            elif t == 0xFE:
                hid = struct.unpack_from(">I", d, off)[0]
                heap = {ord("Z"): "zygote", ord("I"): "image", ord("A"): "app"}.get(hid, None)
                heap = self.strings.get(self._id(off + 4), heap or "app")
                off += 4 + I
            elif t == 0x20:
                cid = self._id(off); off += I + 4
                self.class_super[cid] = self._id(off); off += 6 * I
                self.inst_size[cid] = struct.unpack_from(">I", d, off)[0]; off += 4
                ncp = struct.unpack_from(">H", d, off)[0]; off += 2
                for _ in range(ncp):
                    ty = d[off + 2]; off += 3 + (BASIC[ty] or I)
                ns = struct.unpack_from(">H", d, off)[0]; off += 2
                statics = []
                for _ in range(ns):
                    name = self.strings.get(self._id(off), "?"); ty = d[off + I]; off += I + 1
                    if ty == 2:
                        statics.append((name, self._id(off)))
                    off += BASIC[ty] or I
                self.class_statics[cid] = statics
                nf = struct.unpack_from(">H", d, off)[0]; off += 2
                fields = []
                for _ in range(nf):
                    fields.append((self.strings.get(self._id(off), "?"), d[off + I])); off += I + 1
                self.class_fields[cid] = fields
            elif t == 0x21:
                oid = self._id(off); cid = self._id(off + I + 4)
                ln = struct.unpack_from(">I", d, off + 2 * I + 4)[0]
                start = off + 2 * I + 8
                if heap == "app":
                    self.obj_class[oid] = cid
                    h = self.hist[cid]; h[0] += 1; h[1] += ln
                    if self.keep_refs:
                        self.instances[oid] = (start, ln)
                off = start + ln
            elif t == 0x22:
                oid = self._id(off); cnt = struct.unpack_from(">I", d, off + I + 4)[0]
                acid = self._id(off + I + 8)
                start = off + 2 * I + 8
                if heap == "app":
                    name = self.class_name.get(acid, "Object[]")
                    self.obj_class[oid] = name
                    h = self.hist[name]; h[0] += 1; h[1] += cnt * I
                    if self.keep_refs:
                        self.obj_arrays[oid] = (start, cnt)
                off = start + cnt * I
            elif t == 0x23:
                oid = self._id(off); cnt = struct.unpack_from(">I", d, off + I + 4)[0]
                ty = d[off + I + 8]
                if heap == "app":
                    name = PRIM_NAME[ty]
                    self.obj_class[oid] = name
                    h = self.hist[name]; h[0] += 1; h[1] += cnt * BASIC[ty]
                    if self.keep_refs:
                        self.prim_size[oid] = cnt * BASIC[ty]
                off += I + 9 + cnt * BASIC[ty]
            elif t == 0xC3:
                off += I + 9
            else:
                raise ValueError("unknown heap sub-tag 0x%02x at %d" % (t, off - 1))

    def name_of(self, key):
        return key if isinstance(key, str) else self.class_name.get(key, hex(key))

    def histogram(self):
        out = defaultdict(lambda: [0, 0])
        for k, (c, b) in self.hist.items():
            o = out[self.name_of(k)]; o[0] += c; o[1] += b
        return out

    def reachable(self):
        """Ids reachable from GC roots and class statics (dumps include garbage)."""
        seen = set(); stack = [r for r in self.roots]
        for st in self.class_statics.values():
            stack.extend(v for _, v in st if v)
        while stack:
            o = stack.pop()
            if o in seen: continue
            seen.add(o)
            stack.extend(v for _, v in self.refs_of(o) if v not in seen)
        return seen

    def live_histogram(self):
        """Like histogram(), but only reachable objects (needs keep_refs)."""
        live = self.reachable()
        out = defaultdict(lambda: [0, 0])
        d, I = self.data, self.idsize
        for o, c in self.obj_class.items():
            if o not in live: continue
            if o in self.instances: b = self.instances[o][1]
            elif o in self.obj_arrays: b = self.obj_arrays[o][1] * I
            else: b = self.prim_size.get(o, 0)
            e = out[self.name_of(c)]; e[0] += 1; e[1] += b
        return out

    def field_layout(self, cid):
        out = []
        while cid:
            out.extend(self.class_fields.get(cid, []))
            cid = self.class_super.get(cid, 0)
        return out

    def refs_of(self, oid):
        """[(field label, referenced id)] for an instance or object array."""
        d, I = self.data, self.idsize
        if oid in self.instances:
            start, _ = self.instances[oid]
            off = start; out = []
            for name, ty in self.field_layout(self.obj_class[oid]):
                if ty == 2:
                    v = self._id(off)
                    if v: out.append((name, v))
                off += BASIC[ty] or I
            return out
        if oid in self.obj_arrays:
            start, cnt = self.obj_arrays[oid]
            return [("[]", self._id(start + i * I)) for i in range(cnt) if self._id(start + i * I)]
        return []


def print_hist(h, top=40):
    rows = sorted(h.items(), key=lambda kv: -kv[1][1])[:top]
    for name, (c, b) in rows:
        print("%10d %12d  %s" % (c, b, name))


def main():
    args = sys.argv[1:]
    if "--refs" in args or "--path" in args:
        mode = "--refs" if "--refs" in args else "--path"
        target = args[args.index(mode) + 1]
        hp = Heap(args[0], keep_refs=True)
        targets = {o for o, c in hp.obj_class.items() if hp.name_of(c) == target}
        print("%d instances of %s" % (len(targets), target))
        rev = defaultdict(list)
        for oid in list(hp.instances) + list(hp.obj_arrays):
            for label, v in hp.refs_of(oid):
                rev[v].append((oid, label))
        for cid, st in hp.class_statics.items():
            for name, v in st:
                if v: rev[v].append((cid, "static " + name))
        if mode == "--refs":
            agg = defaultdict(int)
            for t in targets:
                for src, label in rev.get(t, []):
                    agg["%s.%s" % (hp.name_of(hp.obj_class.get(src, src)), label)] += 1
            for k, v in sorted(agg.items(), key=lambda kv: -kv[1])[:30]:
                print("%8d  %s" % (v, k))
            return
        # BFS from one target back towards a root.
        start = next(iter(targets))
        prev = {start: None}; q = [start]; found = None
        while q and found is None:
            nq = []
            for o in q:
                if o in hp.roots:
                    found = o; break
                for src, label in rev.get(o, []):
                    if src not in prev:
                        prev[src] = (o, label); nq.append(src)
            q = nq
        o = found
        while o is not None:
            nxt = prev[o]
            kind = hp.roots.get(o, "")
            print("%s %s %s" % (hp.name_of(hp.obj_class.get(o, o)),
                                ("--" + nxt[1] + "-->") if nxt else "", kind))
            o = nxt[0] if nxt else None
        return
    live = "--live" in args
    args = [a for a in args if a != "--live"]

    def hist(p):
        return Heap(p, keep_refs=True).live_histogram() if live else Heap(p).histogram()
    a = hist(args[0])
    if len(args) == 1:
        print_hist(a); return
    b = hist(args[1])
    diff = {k: [b.get(k, [0, 0])[0] - a.get(k, [0, 0])[0], b.get(k, [0, 0])[1] - a.get(k, [0, 0])[1]]
            for k in set(a) | set(b)}
    print("total app heap: %d -> %d bytes" % (sum(v[1] for v in a.values()), sum(v[1] for v in b.values())))
    print("   +count      +bytes  class")
    print_hist(diff)


if __name__ == "__main__":
    main()
