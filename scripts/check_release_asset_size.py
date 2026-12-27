#!/usr/bin/env python3
"""Release asset size gate for funds.db.tar.gz.

GitHub release uploads fail above 2 GiB, so assets are kept below a decimal
safety threshold (default 1.9 GB) with room to spare before the hard
2 GiB limit.  Exit codes: 0 = within limits, 1 = too large, 2 = bad
arguments or missing/non-regular file (fails closed).
"""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

DEFAULT_HARD_LIMIT_BYTES = 2147483648  # 2 GiB: GitHub release upload ceiling
DEFAULT_SAFETY_LIMIT_BYTES = 1900000000  # 1.9 GB decimal safety threshold


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="check_release_asset_size",
        description="Fail closed when a release asset grows beyond the "
                    "safety/hard size limits.")
    parser.add_argument("path", help="path to the release asset")
    parser.add_argument("--hard-limit-bytes", type=int,
                        default=DEFAULT_HARD_LIMIT_BYTES,
                        help=f"hard ceiling in bytes "
                             f"(default: {DEFAULT_HARD_LIMIT_BYTES})")
    parser.add_argument("--safety-limit-bytes", type=int,
                        default=DEFAULT_SAFETY_LIMIT_BYTES,
                        help=f"decimal safety threshold in bytes "
                             f"(default: {DEFAULT_SAFETY_LIMIT_BYTES})")
    args = parser.parse_args(argv)

    if args.hard_limit_bytes < 0 or args.safety_limit_bytes < 0:
        parser.error("limits must be non-negative")
        return 2
    if args.safety_limit_bytes >= args.hard_limit_bytes:
        print("warning: --safety-limit-bytes is not below the hard limit; "
              "the hard limit will be enforced", file=sys.stderr)

    path = Path(args.path)
    if not path.exists():
        print(f"error: no such file: {path}", file=sys.stderr)
        return 2
    if not path.is_file():
        print(f"error: not a regular file: {path}", file=sys.stderr)
        return 2

    size = path.stat().st_size
    headroom_hard = args.hard_limit_bytes - size
    headroom_safety = args.safety_limit_bytes - size
    print(f"asset: {path}")
    print(f"size: {size} bytes")
    print(f"safety limit: {args.safety_limit_bytes} bytes "
          f"(headroom: {headroom_safety})")
    print(f"hard limit: {args.hard_limit_bytes} bytes "
          f"(headroom: {headroom_hard})")

    if size > args.safety_limit_bytes:
        print("FAIL: asset exceeds the safety limit", file=sys.stderr)
        return 1
    if size >= args.hard_limit_bytes:
        print("FAIL: asset exceeds the hard limit", file=sys.stderr)
        return 1
    print("OK: asset is within the safety and hard limits")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
