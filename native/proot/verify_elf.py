#!/usr/bin/env python3
"""Checks that ELF files are 64-bit little-endian AArch64 and that every PT_LOAD segment is
aligned to at least --min-align bytes (16 KB page devices). Exits non-zero on any mismatch."""
import argparse
import struct
import sys

MACHINES = {"aarch64": 183, "x86_64": 62, "arm": 40, "x86": 3}


def check(path, machine, min_align):
    data = open(path, "rb").read()
    problems = []
    if data[:4] != b"\x7fELF":
        return [f"{path}: not an ELF file"]
    if data[4] != 2:
        problems.append("not ELFCLASS64")
    if data[5] != 1:
        problems.append("not little-endian")
    e_type, e_machine = struct.unpack_from("<HH", data, 0x10)
    if e_machine != MACHINES[machine]:
        problems.append(f"e_machine {e_machine}, expected {MACHINES[machine]} ({machine})")
    e_phoff, = struct.unpack_from("<Q", data, 0x20)
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 0x36)
    loads = 0
    interp = None
    for i in range(e_phnum):
        p_type, p_flags, p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align = struct.unpack_from("<IIQQQQQQ", data, e_phoff + i * e_phentsize)
        if p_type == 1:
            loads += 1
            if p_align < min_align:
                problems.append(f"PT_LOAD #{loads} aligned to {p_align}, needs >= {min_align}")
        if p_type == 3:
            interp = data[p_offset:p_offset + p_filesz].rstrip(b"\x00").decode()
    kind = {2: "EXEC", 3: "DYN"}.get(e_type, str(e_type))
    print(f"{path}: ELF64 {machine if not problems else e_machine} type={kind} PT_LOAD={loads} interp={interp}")
    return [f"{path}: {p}" for p in problems]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--machine", default="aarch64", choices=sorted(MACHINES))
    ap.add_argument("--min-align", type=int, default=16384)
    ap.add_argument("files", nargs="+")
    args = ap.parse_args()
    problems = [p for f in args.files for p in check(f, args.machine, args.min_align)]
    for p in problems:
        print("ERROR " + p, file=sys.stderr)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
