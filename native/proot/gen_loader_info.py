#!/usr/bin/env python3
"""Writes PRoot's loader/loader-info.c from the loader ELF's symbol table.

Equivalent to PRoot's `readelf -s loader/loader | gawk -f loader/loader-info.awk`: the offset
of the `pokedata_workaround` symbol from `_start`. Pure Python, 64-bit little-endian ELF only.
"""
import struct
import sys


def symbols(path):
    data = open(path, "rb").read()
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise SystemExit(f"{path}: not a 64-bit little-endian ELF")
    e_shoff, = struct.unpack_from("<Q", data, 0x28)
    e_shentsize, e_shnum = struct.unpack_from("<HH", data, 0x3A)
    sections = []
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        name, typ, flags, addr, offset, size, link, info, align, entsize = struct.unpack_from("<IIQQQQIIQQ", data, off)
        sections.append((typ, offset, size, link, entsize))
    out = {}
    for typ, offset, size, link, entsize in sections:
        if typ not in (2, 11):  # SHT_SYMTAB, SHT_DYNSYM
            continue
        str_off = sections[link][1]
        for j in range(size // entsize):
            st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, offset + j * entsize)
            end = data.index(b"\x00", str_off + st_name)
            out[data[str_off + st_name:end].decode()] = st_value
    return out


def main():
    syms = symbols(sys.argv[1])
    for needed in ("pokedata_workaround", "_start"):
        if needed not in syms:
            raise SystemExit(f"symbol {needed} not found in {sys.argv[1]}")
    print("#include <unistd.h>")
    print(f"const ssize_t offset_to_pokedata_workaround={syms['pokedata_workaround'] - syms['_start']};")


if __name__ == "__main__":
    main()
