#!/usr/bin/env python3
"""Read-only verification that display names match the Android classifier.

For every distinct ``(scheme_name, plan, option)`` tuple found in Plan/Option
layout CSVs under ``--data-dir`` (default ``data/2026``):

* compute the target ``(plan, option)`` classification — explicitly
  recognized Plan/Option field values win, otherwise the Android
  raw-field fallback (``classifyPlan/Option(plan, name)``);
* compose the display name twice and assert the composed result classifies
  to the target pair (parity) and that the second composition is identical
  (idempotency).

Fails (nonzero) on parity mismatches, unresolvable plan conflicts, or a
wrong Plan/Option file count.  Prints a failure/warning summary; never
writes CSVs.  Manual tool — not part of the release workflow.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

# allow running from the repository root without PYTHONPATH
_SRC = Path(__file__).resolve().parent.parent / "src"
if str(_SRC) not in sys.path:
    sys.path.insert(0, str(_SRC))

from amfi.amfi_csv import (
    AmfiColumn,
    _android_classify_option,
    _android_classify_plan,
    _recognized_option,
    _recognized_plan,
    classify_display_name,
    compose_scheme_display_name,
    parse_amfi_bytes,
)


def target_classification(name: str, plan: str, option: str) -> tuple[str, str]:
    """Explicit recognized fields win; otherwise the Android raw fallback."""
    target_plan = _recognized_plan(plan) or _android_classify_plan(plan, name)
    target_option = _recognized_option(option) or _android_classify_option(option, name)
    return target_plan, target_option


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="verify_display_names",
        description="Verify display-name composition parity against the "
                    "Android classifier (read-only).")
    parser.add_argument("--data-dir", default="data/2026",
                        help="directory containing YYYY/MM/DD.csv files "
                             "(default: data/2026)")
    parser.add_argument("--expected-plan-option-files", type=int, default=None,
                        help="expected number of Plan/Option layout CSVs "
                             "(snapshot check; 125 was the count when this "
                             "tool was written)")
    args = parser.parse_args(argv)

    data_dir = Path(args.data_dir)
    csv_files = sorted(p for p in data_dir.rglob("*.csv") if p.is_file())
    plan_files = 0
    tuples: dict[tuple[str, str, str], tuple[int, str, int]] = {}
    failures: list[str] = []
    conflict_warnings: list[str] = []

    for csv_file in csv_files:
        try:
            document = parse_amfi_bytes(csv_file.read_bytes())
        except Exception as exc:  # unparsable file: report and fail
            failures.append(f"{csv_file}: parse error: {exc}")
            continue
        if (AmfiColumn.PLAN in document.layout.columns
                and AmfiColumn.OPTION in document.layout.columns):
            plan_files += 1
            for record in document.records:
                key = (record.scheme_name, record.plan, record.option_type)
                if key not in tuples:
                    tuples[key] = (record.scheme_code,
                                   csv_file.name, record.line_number)

    if args.expected_plan_option_files is not None \
            and plan_files != args.expected_plan_option_files:
        failures.append(
            f"expected {args.expected_plan_option_files} Plan/Option CSVs, "
            f"found {plan_files}")

    for (name, plan, option), (code, file_name, line_number) in sorted(
            tuples.items(), key=lambda item: item[1][0]):
        target = target_classification(name, plan, option)
        warnings: list[str] = []
        composed = compose_scheme_display_name(name, plan, option,
                                               warnings=warnings)
        actual = classify_display_name(composed)
        if actual != target:
            failures.append(
                f"scheme {code} ({file_name}:{line_number}) "
                f"name={name!r} plan={plan!r} option={option!r}: "
                f"composed {composed!r} classifies {actual}, expected {target}")
        second = compose_scheme_display_name(composed, plan, option)
        if second != composed:
            failures.append(
                f"scheme {code} ({file_name}:{line_number}) "
                f"name={name!r}: composition is not idempotent "
                f"({composed!r} -> {second!r})")
        if "unresolvable_plan_conflict" in warnings:
            failures.append(
                f"scheme {code} ({file_name}:{line_number}) "
                f"name={name!r} plan={plan!r}: unresolvable_plan_conflict")
        if "plan_name_conflict" in warnings:
            conflict_warnings.append(
                f"scheme {code} ({file_name}:{line_number}) "
                f"name={name!r} plan={plan!r}: plan_name_conflict repaired")

    print(f"CSV files scanned: {len(csv_files)} "
          f"(Plan/Option layout: {plan_files})")
    print(f"distinct (name, plan, option) tuples: {len(tuples)}")
    print(f"plan_name_conflict warnings: {len(conflict_warnings)}")
    for warning in conflict_warnings:
        print(f"warning: {warning}")
    if failures:
        print(f"FAILURES: {len(failures)}", file=sys.stderr)
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print("all display names compose with Android-parity classification")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
