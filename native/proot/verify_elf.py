#!/usr/bin/env python3
"""Checks that ELF files (32-bit or 64-bit, little-endian) match --machine and that every PT_LOAD
segment is aligned to at least --min-align bytes. Exits non-zero on any mismatch."""
import argparse
import struct
import sys

MACHINES = {"aarch64": (183, 2), "x86_64": (62, 2), "arm": (40, 1), "x86": (3, 1)}


def check(path, machine, min_align):
    data = open(path, "rb").read()
    problems = []
    if data[:4] != b"\x7fELF":
        return [f"{path}: not an ELF file"]
    expected_machine, expected_class = MACHINES[machine]
    elf_class = data[4]
    if elf_class != expected_class:
        problems.append(f"ELF class {elf_class}, expected {expected_class} ({'ELF64' if expected_class == 2 else 'ELF32'})")
    if data[5] != 1:
        problems.append("not little-endian")
    e_type, e_machine = struct.unpack_from("<HH", data, 0x10)
    if e_machine != expected_machine:
        problems.append(f"e_machine {e_machine}, expected {expected_machine} ({machine})")

    loads = 0
    interp = None
    if elf_class == 2:
        e_phoff, = struct.unpack_from("<Q", data, 0x20)
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 0x36)
        for i in range(e_phnum):
            p_type, _p_flags, p_offset, _p_vaddr, _p_paddr, p_filesz, _p_memsz, p_align = struct.unpack_from(
                "<IIQQQQQQ", data, e_phoff + i * e_phentsize
            )
            if p_type == 1:
                loads += 1
                if p_align < min_align:
                    problems.append(f"PT_LOAD #{loads} aligned to {p_align}, needs >= {min_align}")
            elif p_type == 3:
                interp = data[p_offset:p_offset + p_filesz].rstrip(b"\x00").decode(errors="replace")
    elif elf_class == 1:
        e_phoff, = struct.unpack_from("<I", data, 0x1C)
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 0x2A)
        for i in range(e_phnum):
            p_type, p_offset, _p_vaddr, _p_paddr, p_filesz, _p_memsz, _p_flags, p_align = struct.unpack_from(
                "<IIIIIIII", data, e_phoff + i * e_phentsize
            )
            if p_type == 1:
                loads += 1
                if p_align < min_align:
                    problems.append(f"PT_LOAD #{loads} aligned to {p_align}, needs >= {min_align}")
            elif p_type == 3:
                interp = data[p_offset:p_offset + p_filesz].rstrip(b"\x00").decode(errors="replace")

    kind = {2: "EXEC", 3: "DYN"}.get(e_type, str(e_type))
    class_label = "ELF64" if elf_class == 2 else "ELF32"
    print(f"{path}: {class_label} {machine if not problems else e_machine} type={kind} PT_LOAD={loads} interp={interp}")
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
