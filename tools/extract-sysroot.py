#!/usr/bin/env python3
"""Rebuild runtime/sysroot/armeabi-v7a without WSL or debugfs.

Same job as runtime/sysroot/tools/fetch-sysroot.sh, for Windows hosts:
reads the official Android 7.0 armeabi-v7a system.img (an ext4 image whose
root is /system) with a small read-only ext4 reader, copies the eight bionic
files and checks every one against runtime/sysroot/CHECKSUMS.txt.

Install the image first with:
  sdkmanager "system-images;android-24;default;armeabi-v7a"

Usage:
  python tools/extract-sysroot.py <sdk-dir>
"""
import hashlib
import os
import struct
import sys

FILES = [
    ("/bin/linker", "bin/linker"),
    ("/lib/libc.so", "lib/libc.so"),
    ("/lib/libm.so", "lib/libm.so"),
    ("/lib/libdl.so", "lib/libdl.so"),
    ("/lib/libstdc++.so", "lib/libstdc++.so"),
    ("/lib/libz.so", "lib/libz.so"),
    ("/lib/libc++.so", "lib/libc++.so"),
    ("/lib/libcutils.so", "lib/libcutils.so"),
]

SPARSE_MAGIC = 0xED26FF3A


class Ext4:
    def __init__(self, f):
        self.f = f
        sb = self.read(1024, 1024)
        if struct.unpack_from("<H", sb, 0x38)[0] != 0xEF53:
            raise ValueError("not an ext4 image")
        self.block = 1024 << struct.unpack_from("<I", sb, 0x18)[0]
        self.inodes_per_group = struct.unpack_from("<I", sb, 0x28)[0]
        self.first_data_block = struct.unpack_from("<I", sb, 0x14)[0]
        rev = struct.unpack_from("<I", sb, 0x4C)[0]
        self.inode_size = struct.unpack_from("<H", sb, 0x58)[0] if rev else 128
        incompat = struct.unpack_from("<I", sb, 0x60)[0]
        self.desc_size = 32
        if incompat & 0x80:  # 64bit
            self.desc_size = max(32, struct.unpack_from("<H", sb, 0xFE)[0])

    def read(self, off, n):
        self.f.seek(off)
        data = self.f.read(n)
        if len(data) != n:
            raise ValueError("short read")
        return data

    def inode(self, num):
        group, index = divmod(num - 1, self.inodes_per_group)
        gdt = (self.first_data_block + 1) * self.block
        desc = self.read(gdt + group * self.desc_size, self.desc_size)
        table = struct.unpack_from("<I", desc, 8)[0]
        if self.desc_size >= 64:
            table |= struct.unpack_from("<I", desc, 0x28)[0] << 32
        return self.read(table * self.block + index * self.inode_size, self.inode_size)

    def blocks(self, ino):
        """Yield (logical block, physical block, count) runs of an inode."""
        flags = struct.unpack_from("<I", ino, 0x20)[0]
        iblock = ino[0x28:0x28 + 60]
        if flags & 0x80000:  # extents
            yield from self._extents(iblock)
        else:
            for i in range(12):
                b = struct.unpack_from("<I", iblock, i * 4)[0]
                if b:
                    yield (i, b, 1)
            per = self.block // 4
            ind = struct.unpack_from("<3I", iblock, 48)
            yield from self._indirect(ind[0], 1, 12, per)
            yield from self._indirect(ind[1], 2, 12 + per, per)
            yield from self._indirect(ind[2], 3, 12 + per + per * per, per)

    def _indirect(self, blk, level, logical, per):
        if not blk:
            return
        ptrs = struct.unpack("<%dI" % per, self.read(blk * self.block, self.block))
        span = per ** (level - 1)
        for i, p in enumerate(ptrs):
            if not p:
                continue
            if level == 1:
                yield (logical + i, p, 1)
            else:
                yield from self._indirect(p, level - 1, logical + i * span, per)

    def _extents(self, node):
        magic, entries, _max, depth = struct.unpack_from("<HHHH", node, 0)
        if magic != 0xF30A:
            raise ValueError("bad extent header")
        for i in range(entries):
            e = node[12 + i * 12: 24 + i * 12]
            if depth == 0:
                logical, length, hi, lo = struct.unpack("<IHHI", e)
                if length > 32768:  # uninitialized extent reads as zeros
                    continue
                yield (logical, (hi << 32) | lo, length)
            else:
                _logical, lo, hi, _unused = struct.unpack("<IIHH", e)
                child = self.read(((hi << 32) | lo) * self.block, self.block)
                yield from self._extents(child)

    def data(self, ino):
        size = struct.unpack_from("<I", ino, 0x04)[0] | (struct.unpack_from("<I", ino, 0x6C)[0] << 32)
        out = bytearray(size)
        for logical, phys, count in self.blocks(ino):
            start = logical * self.block
            if start >= size:
                continue
            chunk = self.read(phys * self.block, count * self.block)
            out[start:start + len(chunk)] = chunk[: size - start]
        return bytes(out[:size])

    def lookup(self, path):
        num = 2
        for part in [p for p in path.split("/") if p]:
            entries = self.data(self.inode(num))
            pos, found = 0, None
            while pos + 8 <= len(entries):
                inum, rec_len, name_len = struct.unpack_from("<IHB", entries, pos)
                if rec_len < 8:
                    break
                if inum and entries[pos + 8: pos + 8 + name_len].decode("latin1") == part:
                    found = inum
                    break
                pos += rec_len
            if found is None:
                raise FileNotFoundError(path)
            num = found
        ino = self.inode(num)
        mode = struct.unpack_from("<H", ino, 0)[0]
        if mode & 0xF000 == 0xA000:  # symlink: follow it inside /system
            size = struct.unpack_from("<I", ino, 0x04)[0]
            target = ino[0x28:0x28 + size] if size < 60 else self.data(ino)
            target = target.decode("latin1")
            if target.startswith("/system/"):
                target = target[len("/system"):]
            elif not target.startswith("/"):
                target = os.path.join(os.path.dirname(path), target).replace("\\", "/")
            return self.lookup(target)
        return ino


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    sdk = sys.argv[1]
    image = os.path.join(sdk, "system-images", "android-24", "default", "armeabi-v7a", "system.img")
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "runtime", "sysroot")
    dest = os.path.join(root, "armeabi-v7a")
    sums = {}
    with open(os.path.join(root, "CHECKSUMS.txt")) as fh:
        for line in fh:
            parts = line.split()
            if len(parts) == 3:
                sums[parts[2]] = parts[0]
    with open(image, "rb") as f:
        if struct.unpack("<I", f.read(4))[0] == SPARSE_MAGIC:
            sys.exit("system.img is an Android sparse image; convert it with simg2img first")
        fs = Ext4(f)
        for guest, rel in FILES:
            data = fs.data(fs.lookup(guest))
            digest = hashlib.sha1(data).hexdigest()
            if sums.get(rel) != digest:
                sys.exit("extract-sysroot: %s does not match CHECKSUMS.txt (%s)" % (rel, digest))
            target = os.path.join(dest, rel)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with open(target, "wb") as out:
                out.write(data)
            print("extract-sysroot: %s -> %s (verified)" % (guest, rel))
    print("extract-sysroot: wrote verified %s" % dest)


if __name__ == "__main__":
    main()
