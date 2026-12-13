#!/usr/bin/env python3
"""Minimal zipalign: rewrite zip aligning STORED entries (.so -> 4096, others -> 4).
Run BEFORE apksigner signing. Usage: zipalign.py in.apk out.apk"""
import struct
import sys
import zipfile
import zlib

src, dst = sys.argv[1], sys.argv[2]
zin = zipfile.ZipFile(src, "r")
entries = []
for info in zin.infolist():
    data = zin.read(info.filename)
    entries.append((info, data))

with open(dst, "wb") as f:
    central = []
    for info, data in entries:
        name = info.filename.encode("utf-8")
        is_so = info.filename.endswith(".so")
        align = 4096 if (is_so and info.compress_type == zipfile.ZIP_STORED) else 4
        # local header: sig(4) ver(2) flags(2) method(2) time(2) date(2)
        # crc(4) csize(4) usize(4) nlen(2) elen(2)
        method = info.compress_type
        if method == zipfile.ZIP_DEFLATED:
            comp = zlib.compressobj(6, zlib.DEFLATED, -15)
            payload = comp.compress(data) + comp.flush()
        else:
            payload = data
        crc = zlib.crc32(data) & 0xFFFFFFFF
        offset = f.tell()
        # extra-field padding so payload starts at aligned offset
        header_len = 30 + len(name)
        pad = (-(offset + header_len)) % align
        extra = b"\x00" * pad
        f.write(struct.pack(
            "<IHHHHHIIIHH",
            0x04034B50, 20, 0, method, 0, 0x21,
            crc, len(payload), len(data), len(name), len(extra)))
        f.write(name)
        f.write(extra)
        f.write(payload)
        central.append((info, offset, crc, len(payload), len(extra)))
    cd_start = f.tell()
    for info, offset, crc, csize, elen in central:
        name = info.filename.encode("utf-8")
        f.write(struct.pack(
            "<IHHHHHHIIIHHHHHII",
            0x02014B50, 20, 20, 0, info.compress_type, 0, 0x21,
            crc, csize, info.file_size, len(name), elen, 0, 0, 0,
            info.external_attr, offset))
        f.write(name)
        f.write(b"\x00" * elen)
    cd_size = f.tell() - cd_start
    f.write(struct.pack(
        "<IHHHHIIH",
        0x06054B50, 0, 0, len(central), len(central), cd_size, cd_start, 0))
print(f"aligned {len(central)} entries -> {dst}")
