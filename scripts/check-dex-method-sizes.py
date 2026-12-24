#!/usr/bin/env python3
"""Fail if any DEX method in an APK exceeds the safe 16-bit code-unit limit.

DEX stores `insns_size` as 32-bit, so R8/D8 allow methods longer than 65,535
16-bit code units even though ART's interpreter can overflow offsets in them.
"""

from __future__ import annotations

import argparse
import struct
import sys
import zipfile


def read_uleb128(data: bytes, pos: int) -> tuple[int, int]:
    result = 0
    shift = 0
    while True:
        byte = data[pos]
        pos += 1
        result |= (byte & 0x7F) << shift
        if (byte & 0x80) == 0:
            return result, pos
        shift += 7


def iter_dex_methods(data: bytes):
    _, string_ids_off = struct.unpack_from("<II", data, 56)
    _, type_ids_off = struct.unpack_from("<II", data, 64)
    _, method_ids_off = struct.unpack_from("<II", data, 88)
    class_defs_size, class_defs_off = struct.unpack_from("<II", data, 96)

    def get_string(idx: int) -> str:
        off = struct.unpack_from("<I", data, string_ids_off + idx * 4)[0]
        _, pos = read_uleb128(data, off)
        end = data.index(0, pos)
        return data[pos:end].decode("utf-8", errors="replace")

    def get_method(idx: int) -> str:
        class_idx, _, name_idx = struct.unpack_from("<HHI", data, method_ids_off + idx * 8)
        type_str_idx = struct.unpack_from("<I", data, type_ids_off + class_idx * 4)[0]
        return f"{get_string(type_str_idx)}->{get_string(name_idx)}"

    def walk_methods(count: int, pos: int) -> int:
        method_idx = 0
        for _ in range(count):
            diff, pos = read_uleb128(data, pos)
            _, pos = read_uleb128(data, pos)
            code_off, pos = read_uleb128(data, pos)
            method_idx += diff
            if code_off:
                _, _, _, tries, _, insns_size = struct.unpack_from("<HHHHII", data, code_off)
                yield_item = (insns_size, tries, get_method(method_idx))
                yield yield_item
        return pos

    for i in range(class_defs_size):
        class_data_off = struct.unpack_from("<I", data, class_defs_off + i * 32 + 24)[0]
        if not class_data_off:
            continue
        pos = class_data_off
        static_fields, pos = read_uleb128(data, pos)
        instance_fields, pos = read_uleb128(data, pos)
        direct_methods, pos = read_uleb128(data, pos)
        virtual_methods, pos = read_uleb128(data, pos)
        for _ in range(static_fields + instance_fields):
            _, pos = read_uleb128(data, pos)
            _, pos = read_uleb128(data, pos)
        gen = walk_methods(direct_methods, pos)
        while True:
            try:
                yield next(gen)
            except StopIteration as stop:
                pos = stop.value
                break
        yield from walk_methods(virtual_methods, pos)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", help="Path to the APK file to inspect.")
    parser.add_argument(
        "--max-units",
        type=int,
        default=32768,
        help="Maximum allowed DEX code units per method (default: 32768, half of 65535).",
    )
    parser.add_argument(
        "--warn-units",
        type=int,
        default=20000,
        help="Print methods above this size for visibility (default: 20000).",
    )
    args = parser.parse_args()

    oversized: list[tuple[int, int, str, str]] = []
    warnings: list[tuple[int, int, str, str]] = []

    with zipfile.ZipFile(args.apk) as zf:
        for name in sorted(zf.namelist()):
            if not name.endswith(".dex"):
                continue
            data = zf.read(name)
            for insns_size, tries, method in iter_dex_methods(data):
                if insns_size > args.max_units:
                    oversized.append((insns_size, tries, name, method))
                elif insns_size > args.warn_units:
                    warnings.append((insns_size, tries, name, method))

    for insns_size, tries, dex_name, method in sorted(warnings, reverse=True):
        print(f"WARN  {dex_name}: {insns_size:6d} units (tries={tries:3d}) {method}")

    if oversized:
        for insns_size, tries, dex_name, method in sorted(oversized, reverse=True):
            print(
                f"ERROR {dex_name}: {insns_size:6d} units (tries={tries:3d}) {method} "
                f"(limit {args.max_units})",
                file=sys.stderr,
            )
        return 1

    print(f"OK: all DEX methods in {args.apk} are <= {args.max_units} code units.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
