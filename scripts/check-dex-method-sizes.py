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
import zlib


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
    if len(data) < 112 or data[:4] != b"dex\n":
        raise ValueError("invalid DEX header")
    endian_tag = struct.unpack_from("<I", data, 40)[0]
    if endian_tag != 0x12345678:
        raise ValueError(f"unsupported DEX endian tag: 0x{endian_tag:08x}")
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


def check_apk(apk: str, max_units: int, warn_units: int) -> bool:
    oversized: list[tuple[int, int, str, str]] = []
    warnings: list[tuple[int, int, str, str]] = []

    try:
        with zipfile.ZipFile(apk) as zf:
            dex_files = sorted(name for name in zf.namelist() if "/" not in name and name.endswith(".dex"))
            if not dex_files:
                print(f"ERROR {apk}: no DEX files found.", file=sys.stderr)
                return False
            for name in dex_files:
                data = zf.read(name)
                for insns_size, tries, method in iter_dex_methods(data):
                    if insns_size > max_units:
                        oversized.append((insns_size, tries, name, method))
                    elif insns_size > warn_units:
                        warnings.append((insns_size, tries, name, method))
    except (OSError, zipfile.BadZipFile, zlib.error, struct.error, IndexError, ValueError) as exc:
        print(f"ERROR {apk}: failed to inspect DEX files ({exc}).", file=sys.stderr)
        return False

    for insns_size, tries, dex_name, method in sorted(warnings, reverse=True):
        print(f"WARN  {apk}:{dex_name}: {insns_size:6d} units (tries={tries:3d}) {method}")

    if oversized:
        for insns_size, tries, dex_name, method in sorted(oversized, reverse=True):
            print(
                f"ERROR {apk}:{dex_name}: {insns_size:6d} units (tries={tries:3d}) {method} "
                f"(limit {max_units})",
                file=sys.stderr,
            )
        return False

    print(f"OK: all DEX methods in {apk} are <= {max_units} code units.")
    return True


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apks", nargs="+", help="APK files to inspect.")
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
    failed = False
    for apk in args.apks:
        if not check_apk(apk, args.max_units, args.warn_units):
            failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
