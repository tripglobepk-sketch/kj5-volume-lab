#!/usr/bin/env python3
"""Unpack the Tecno/MTK `super.img` that ships in SP Flash packages.

Two formats in one file:
  1. Android sparse image (magic 0xed26ff3a) - read chunk by chunk, never
     materialised as a whole (the KJ5 image is 8 GiB raw, 4.3 GiB on disk).
  2. Inside it, an MTK-modified LP (logical partition) metadata block whose
     structs are shifted relative to AOSP liblp:
        geometry at 4096, metadata header at 12288, header_size 256,
        table offsets relative to metadata + 256,
        descriptors at header offset 80/92/104/116 (AOSP: 24/36/48/60).
     AOSP lpunpack refuses this image; this script detects both layouts.

Verified against KJ5_MT6768_IN_V621_MXML (Android 13, erofs partitions, A/B).

    python3 lpunpack_mtk.py info   super.img
    python3 lpunpack_mtk.py unpack super.img out/ [name ...]

Raise the file-size limit first if the shell has one (`ulimit -f 8388608`):
the 4 GiB default soft limit is what makes gdown die with EFBIG at 4.29 GB.

Extracting partitions needs only a normal user: the output files are plain
partition images (erofs / ext4). Read them with
  fsck.erofs --extract=dir system.img        (erofs-utils, Ubuntu package)
  debugfs -R "rdump /etc out" vendor.img     (e2fsprogs, for the ext4 tr_* parts)
"""

import os
import struct
import sys

BLK = 4096
LP_MAGIC = b"\x30\x50\x4c\x41"  # "LPA0" little-endian 0x414c5030
SPARSE_MAGIC = 0xED26FF3A
TARGET_LINEAR = 0  # LP_TARGET_TYPE_LINEAR (0 = linear, 1 = zero, 2 = none)


class SparseImage:
    """Random access to the logical (un-sparsed) device of a .img file."""

    def __init__(self, path):
        self.f = open(path, "rb")
        magic, major, minor, fhs, chs, blk, total_blocks, chunks, _ = struct.unpack(
            "<IHHHHIIII", self.f.read(28)
        )
        if magic != SPARSE_MAGIC:
            raise SystemExit(
                "%s is not an Android sparse image (magic %#x)" % (path, magic)
            )
        self.blk = blk
        self.blocks = 0
        self.chunks = []
        self.f.seek(fhs)
        pos = 0
        for _ in range(chunks):
            ctype, _, cb, _total = struct.unpack("<HHII", self.f.read(chs))
            data_at = self.f.tell()
            if ctype == 0xCAC1:  # raw
                self.chunks.append((pos, ctype, cb, data_at, None))
                self.f.seek(data_at + cb * blk)
            elif ctype == 0xCAC2:  # fill (4-byte pattern)
                pattern = self.f.read(4)
                self.chunks.append((pos, ctype, cb, data_at, pattern))
            elif ctype == 0xCAC3:  # don't care -> zeros
                self.chunks.append((pos, ctype, cb, data_at, None))
            elif ctype == 0xCAC4:  # crc32, no payload in the device
                self.f.read(cb * 4)
            else:
                raise SystemExit("unknown sparse chunk type %#x" % ctype)
            pos += cb
        self.blocks = pos
        self.starts = [c[0] for c in self.chunks]

    def read(self, off, size):
        """Read `size` bytes at byte offset `off` of the logical device."""
        import bisect

        first = off // self.blk
        last = (off + size + self.blk - 1) // self.blk
        i = max(bisect.bisect_right(self.starts, first) - 1, 0)
        out = bytearray()
        blk = self.blk
        while first < last:
            if i >= len(self.chunks):
                out += bytes((last - first) * blk)
                break
            cstart, ctype, cblocks, data_at, pattern = self.chunks[i]
            inside = first - cstart
            take = min(last - first, cblocks - inside)
            if ctype == 0xCAC1:
                self.f.seek(data_at + inside * blk)
                want = take * blk
                while want:
                    data = self.f.read(min(want, 1 << 24))
                    out += data
                    want -= len(data)
            elif ctype == 0xCAC2:
                out += pattern * (take * blk // 4)
            else:
                out += bytes(take * blk)
            first += take
            i += 1
        rel = off - (off // self.blk) * self.blk
        return bytes(out[rel:rel + size])


def find_tables(header):
    """Return the descriptor offset for this header (MTK layout, else AOSP)."""
    for off in (80, 24):
        if len(header) < off + 48:
            continue
        try:
            fields = struct.unpack("<" + "I" * 12, header[off:off + 48])
        except struct.error:
            continue
        po, pn, ps = fields[0:3]
        eo, en, es = fields[3:6]
        go, gn, gs = fields[6:9]
        if 0 < pn < 512 and ps == 52 and es == 24 and gs == 48 and 0 < gn < 64:
            return off, (po, pn, ps), (eo, en, es), (go, gn, gs), fields[9:12]
    raise SystemExit("could not locate the LP tables (unknown layout)")


def read_metadata(img):
    meta_at = None
    probe = img.read(0, min(256 * 1024, img.blocks * img.blk))
    for candidate in (2 * BLK, 3 * BLK, 1 * BLK):  # AOSP 8192, MTK 12288
        if probe[candidate:candidate + 4] == LP_MAGIC:
            meta_at = candidate
            break
    if meta_at is None:
        raise SystemExit("no LP metadata header found in the first 256 KiB")
    header = img.read(meta_at, 4096)[:256]
    magic, major, minor, hsize = struct.unpack("<IHHI", header[:12])
    if magic != 0x414C5030:
        raise SystemExit("bad LP header magic %#x" % magic)
    off, parts_desc, extents_desc, groups_desc, _blkdev = find_tables(header)
    base = meta_at + hsize  # table offsets are relative to after the header
    biggest = max(d[0] + d[1] * d[2] for d in (parts_desc, extents_desc, groups_desc))
    tables = img.read(base, biggest)
    print(
        "LP metadata at %d, v%d.%d, header %d B, descriptors at +%d, tables at +%d"
        % (meta_at, major, minor, hsize, off, base)
    )
    return tables, parts_desc, extents_desc, groups_desc


def parse(img):
    tables, pdesc, edesc, gdesc = read_metadata(img)

    def entries(desc, size, unpack):
        start, count, _ = desc
        return [
            unpack(tables[start + i * size: start + (i + 1) * size])
            for i in range(count)
        ]

    def part(b):
        name = b[:36].split(b"\x00")[0].decode("utf-8", "ignore")
        attr, first_extent, num_extents, group = struct.unpack("<IIII", b[36:52])
        return name, attr, first_extent, num_extents, group

    def extent(b):
        sectors, target_type, target_data, target_source = struct.unpack("<QIQI", b[:24])
        return sectors, target_type, target_data, target_source

    def group(b):
        name = b[:36].split(b"\x00")[0].decode("utf-8", "ignore")
        return name

    partitions = entries(pdesc, 52, part)
    extents = entries(edesc, 24, extent)
    groups = [group(b) for b in entries(gdesc, 48, group)]

    result = []
    for name, attr, first, count, group_index in partitions:
        size = sum(extents[first + k][0] for k in range(count)) * 512
        result.append((name, attr, first, count, group_index, size))
    return groups, extents, result


def cmd_info(path):
    img = SparseImage(path)
    print(
        "sparse: %d blocks of %d B = %.2f GiB, %d chunks"
        % (img.blocks, img.blk, img.blocks * img.blk / 2 ** 30, len(img.chunks))
    )
    groups, extents, parts = parse(img)
    print("groups:", groups)
    print("extents (%d):" % len(extents))
    for i, (sectors, target_type, target_data, source) in enumerate(extents):
        print(
            "  %2d  %8.1f MiB  type %d  @ %.1f MiB  src %d"
            % (i, sectors / 2048, target_type, target_data / 2048, source)
        )
    print("partitions (%d):" % len(parts))
    total = 0
    for name, attr, first, count, group, size in parts:
        state = "" if count else "   (empty)"
        print(
            "  %-16s %9.1f MiB  extents %d..%d  group %d%s"
            % (name, size / 2 ** 20, first, first + count - 1, group, state)
        )
        total += size
    print("total %.2f GiB" % (total / 2 ** 30))


def cmd_unpack(path, outdir, only):
    img = SparseImage(path)
    _groups, extents, parts = parse(img)
    os.makedirs(outdir, exist_ok=True)
    for name, _attr, first, count, _group, size in parts:
        if count == 0:
            continue
        if only and name not in only:
            continue
        dest = os.path.join(outdir, name + ".img")
        with open(dest, "wb") as out:
            pos = 0
            for k in range(count):
                sectors, target_type, target_data, _src = extents[first + k]
                nbytes = sectors * 512
                if target_type == TARGET_LINEAR:
                    off = target_data * 512
                    left = nbytes
                    while left:
                        chunk = min(left, 1 << 25)
                        out.write(img.read(off, chunk))
                        off += chunk
                        left -= chunk
                else:  # zero / none -> hole
                    out.seek(nbytes, os.SEEK_CUR)
                pos += nbytes
            out.truncate(pos)
        print("wrote %s (%.1f MiB)" % (dest, os.path.getsize(dest) / 2 ** 20))


def main(argv):
    usage = "usage: lpunpack_mtk.py info <super.img>\n       lpunpack_mtk.py unpack <super.img> <outdir> [partition ...]"
    if len(argv) < 3:
        raise SystemExit(usage)
    if argv[1] == "info":
        cmd_info(argv[2])
    elif argv[1] == "unpack":
        if len(argv) < 4:
            raise SystemExit(usage)
        cmd_unpack(argv[2], argv[3], set(argv[4:]))
    else:
        raise SystemExit(usage)


if __name__ == "__main__":
    main(sys.argv)
