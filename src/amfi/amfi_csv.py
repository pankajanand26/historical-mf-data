"""Shared AMFI NAV-history CSV parser, merge engine, and display composer.

This module is the single source of truth for reading the AMFI
``DownloadNAVHistoryReport_Po.aspx`` daily dumps.  It deliberately knows about
the three observed real header layouts:

* legacy 8-column (``Scheme Code;Scheme Name;...;Repurchase Price;Sale Price;Date``)
* Plan/Option with ``Scheme Name`` (post 2026-08-19)
* Plan/Option with ``NAV Name`` (observed 2026-08-20 .. 2026-08-22)

Headers are mapped strictly **by column name** (never by position), rows are
validated (scheme code digits, non-empty name, strict ``dd-Mmm-yyyy`` dates
via an explicit English month table, NAV tokens rescued only for unambiguous
comma-thousands grouping), and invalid NAVs are retained as rows with
``nav=None`` so that late corrections can upgrade them later.

The merge engine implements the *prefer-incoming* policy (user decision B):
for every ``(scheme_code, date)`` key the latest valid AMFI snapshot wins,
field by field, while an invalid incoming NAV never overwrites a valid
stored one.

The display-name composer mirrors the Android ``AmfiCsvParser`` classifier
so that fund names written to the database match what the app would derive.
Composition is ingestion-only: raw CSV files are never rewritten with
composed names.
"""

from __future__ import annotations

import enum
import math
import re
from dataclasses import dataclass, field
from datetime import date as _date
from typing import Iterable, Mapping, Sequence

__all__ = [
    "AmfiFormatError",
    "AmfiColumn",
    "AmfiLayout",
    "AmfiRecord",
    "SourceKind",
    "SourceEntry",
    "AmfiDocument",
    "MergeResult",
    "parse_amfi_bytes",
    "merge_amfi_documents",
    "classify_display_name",
    "compose_scheme_display_name",
]


class AmfiFormatError(ValueError):
    """Raised when an AMFI payload does not match the expected CSV format."""

    def __init__(self, message: str, line_number: int | None = None):
        super().__init__(message)
        self.line_number = line_number


class AmfiColumn(str, enum.Enum):
    SCHEME_CODE = "Scheme Code"
    SCHEME_NAME = "Scheme Name"
    PLAN = "Plan"
    OPTION = "Option"
    ISIN_PAYOUT = "ISIN Div Payout/ISIN Growth"
    ISIN_REINVESTMENT = "ISIN Div Reinvestment"
    NAV = "Net Asset Value"
    REPURCHASE_PRICE = "Repurchase Price"
    SALE_PRICE = "Sale Price"
    DATE = "Date"


# Canonical physical column orders for the observed layouts.
LEGACY_LAYOUT_COLUMNS = (
    AmfiColumn.SCHEME_CODE,
    AmfiColumn.SCHEME_NAME,
    AmfiColumn.ISIN_PAYOUT,
    AmfiColumn.ISIN_REINVESTMENT,
    AmfiColumn.NAV,
    AmfiColumn.REPURCHASE_PRICE,
    AmfiColumn.SALE_PRICE,
    AmfiColumn.DATE,
)
PLAN_LAYOUT_COLUMNS = (
    AmfiColumn.SCHEME_CODE,
    AmfiColumn.SCHEME_NAME,
    AmfiColumn.PLAN,
    AmfiColumn.OPTION,
    AmfiColumn.ISIN_PAYOUT,
    AmfiColumn.ISIN_REINVESTMENT,
    AmfiColumn.NAV,
    AmfiColumn.DATE,
)

# Header cell name -> column (matching is case-insensitive, whitespace-padded).
_HEADER_NAMES: dict[str, AmfiColumn] = {
    "scheme code": AmfiColumn.SCHEME_CODE,
    "scheme name": AmfiColumn.SCHEME_NAME,
    "nav name": AmfiColumn.SCHEME_NAME,
    "plan": AmfiColumn.PLAN,
    "option": AmfiColumn.OPTION,
    "isin div payout/isin growth": AmfiColumn.ISIN_PAYOUT,
    "isin div reinvestment": AmfiColumn.ISIN_REINVESTMENT,
    "net asset value": AmfiColumn.NAV,
    "repurchase price": AmfiColumn.REPURCHASE_PRICE,
    "sale price": AmfiColumn.SALE_PRICE,
    "date": AmfiColumn.DATE,
}

_REQUIRED_COLUMNS = (
    AmfiColumn.SCHEME_CODE,
    AmfiColumn.ISIN_PAYOUT,
    AmfiColumn.ISIN_REINVESTMENT,
    AmfiColumn.NAV,
    AmfiColumn.DATE,
)

# Category heading prefixes (case-insensitive), mirroring the Android parser.
_CATEGORY_PREFIXES = ("open ended", "close ended", "interval fund", "interval schemes")

_MONTHS = {
    "jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6,
    "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12,
}
_MONTH_ABBR = {1: "Jan", 2: "Feb", 3: "Mar", 4: "Apr", 5: "May", 6: "Jun",
               7: "Jul", 8: "Aug", 9: "Sep", 10: "Oct", 11: "Nov", 12: "Dec"}

_DATE_RE = re.compile(r"^(\d{2})-([A-Za-z]{3})-(\d{4})$")
_CODE_RE = re.compile(r"^[0-9]+$")
_COMMA_GROUPED_RE = re.compile(r"^\d{1,3}(,\d{3})+(\.\d+)?$")
_PLAIN_FLOAT_RE = re.compile(r"^[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?$")

# ISIN placeholder tokens that compare (and clean) as empty.
_ISIN_PLACEHOLDERS = {"", "-", "na", "n.a."}

_SNIPPET_LEN = 60


def _snippet(line: str) -> str:
    s = line.strip()
    if len(s) > _SNIPPET_LEN:
        s = s[:_SNIPPET_LEN] + "..."
    return s


@dataclass(frozen=True)
class AmfiLayout:
    columns: tuple[AmfiColumn, ...]
    header: str  # exact header text without BOM/terminator


@dataclass(frozen=True)
class AmfiRecord:
    scheme_code: int
    scheme_name: str
    plan: str
    option_type: str
    isin_payout: str
    isin_reinvestment: str
    nav_raw: str
    nav: float | None
    date: str  # ISO YYYY-MM-DD
    raw_line: str
    category: str
    amc: str
    raw_category_line: str
    raw_amc_line: str
    line_number: int
    source_position: int


class SourceKind(str, enum.Enum):
    BLANK = "BLANK"
    CATEGORY = "CATEGORY"
    AMC = "AMC"
    DATA = "DATA"


@dataclass(frozen=True)
class SourceEntry:
    kind: SourceKind
    raw_line: str
    line_number: int
    record: AmfiRecord | None = None


@dataclass(frozen=True)
class AmfiDocument:
    source_text: str
    layout: AmfiLayout
    entries: tuple[SourceEntry, ...]
    records: tuple[AmfiRecord, ...]
    invalid_nav_count: int


@dataclass(frozen=True)
class MergeResult:
    updated_text: str | None
    added_count: int
    replaced_count: int
    upgraded_count: int
    updated_count: int


# ---------------------------------------------------------------------------
# Date emission / parsing (locale independent)
# ---------------------------------------------------------------------------

def _emit_date(iso_date: str) -> str:
    """Convert an ISO ``YYYY-MM-DD`` string to zero-padded ``dd-MMM-yyyy``."""
    try:
        d = _date.fromisoformat(iso_date)
    except (ValueError, TypeError) as exc:
        raise ValueError(f"cannot emit non-ISO date {iso_date!r}") from exc
    return f"{d.day:02d}-{_MONTH_ABBR[d.month]}-{d.year:04d}"


def _parse_date_token(token: str, line_number: int) -> str:
    match = _DATE_RE.match(token)
    if not match:
        raise AmfiFormatError(
            f"line {line_number}: invalid date {token!r} (expected dd-Mmm-yyyy)",
            line_number=line_number)
    day_s, mon_s, year_s = match.groups()
    month = _MONTHS.get(mon_s.lower())
    if month is None:
        raise AmfiFormatError(
            f"line {line_number}: unknown month name {mon_s!r}", line_number=line_number)
    try:
        d = _date(int(year_s), month, int(day_s))
    except ValueError as exc:
        raise AmfiFormatError(
            f"line {line_number}: invalid calendar date {token!r}",
            line_number=line_number) from exc
    return d.isoformat()


# ---------------------------------------------------------------------------
# NAV parsing
# ---------------------------------------------------------------------------

def _parse_nav(token: str) -> float | None:
    t = token.strip()
    if not t:
        return None
    if _COMMA_GROUPED_RE.match(t):
        t = t.replace(",", "")
    if not _PLAIN_FLOAT_RE.match(t):
        return None
    try:
        value = float(t)
    except ValueError:
        return None
    if not math.isfinite(value) or value <= 0.0:
        return None
    return value


def _clean_isin(token: str) -> str:
    t = token.strip()
    return "" if t.lower() in _ISIN_PLACEHOLDERS else t


# ---------------------------------------------------------------------------
# Header parsing
# ---------------------------------------------------------------------------

def _split_line(line: str) -> list[str]:
    return line.split(";")


def _drop_trailing_empty(line: str, cells: list[str]) -> list[str]:
    """Drop exactly one trailing empty cell produced by a trailing ``;``."""
    if line.rstrip().endswith(";") and len(cells) > 1 and cells[-1].strip() == "":
        return cells[:-1]
    return cells


def _parse_header(line: str) -> AmfiLayout:
    cells = [c.strip() for c in _split_line(line)]
    # tolerate a single trailing empty cell from a trailing semicolon
    if len(cells) > 1 and cells[-1] == "" and line.rstrip().endswith(";"):
        cells = cells[:-1]
    columns: list[AmfiColumn] = []
    name_column_seen: str | None = None
    for cell in cells:
        if cell == "":
            raise AmfiFormatError(
                f"line 1: empty header cell in {_snippet(line)!r}", line_number=1)
        key = cell.lower()
        column = _HEADER_NAMES.get(key)
        if column is None:
            raise AmfiFormatError(
                f"line 1: unknown header column {cell!r}", line_number=1)
        if column is AmfiColumn.SCHEME_NAME:
            if name_column_seen is not None:
                raise AmfiFormatError(
                    "line 1: ambiguous header: both 'Scheme Name' and "
                    "'NAV Name' columns present", line_number=1)
            name_column_seen = cell
        if column in columns:
            raise AmfiFormatError(
                f"line 1: duplicate header column {cell!r}", line_number=1)
        columns.append(column)

    for required in _REQUIRED_COLUMNS:
        if required is AmfiColumn.SCHEME_NAME:
            continue
        if required not in columns:
            raise AmfiFormatError(
                f"line 1: missing required header column {required.value}",
                line_number=1)
    if AmfiColumn.SCHEME_NAME not in columns:
        raise AmfiFormatError(
            "line 1: missing required name column "
            "('Scheme Name' or 'NAV Name')", line_number=1)
    has_plan = AmfiColumn.PLAN in columns
    has_option = AmfiColumn.OPTION in columns
    if has_plan != has_option:
        raise AmfiFormatError(
            "line 1: 'Plan' and 'Option' columns must appear together or not at all",
            line_number=1)
    has_repurchase = AmfiColumn.REPURCHASE_PRICE in columns
    has_sale = AmfiColumn.SALE_PRICE in columns
    if has_repurchase != has_sale:
        raise AmfiFormatError(
            "line 1: 'Repurchase Price' and 'Sale Price' columns must appear "
            "together or not at all", line_number=1)
    return AmfiLayout(columns=tuple(columns), header=line)


def _looks_like_category(line: str) -> bool:
    lowered = line.strip().lower()
    return lowered.startswith(_CATEGORY_PREFIXES)


# ---------------------------------------------------------------------------
# Line splitting (preserves exact source text; terminators recorded, not kept)
# ---------------------------------------------------------------------------

def _iter_physical_lines(text: str):
    """Yield ``(line_without_terminator, line_number)`` for LF/CRLF/CR text."""
    n = len(text)
    start = 0
    line_number = 1
    i = 0
    while i < n:
        ch = text[i]
        if ch == "\n":
            yield text[start:i], line_number
            i += 1
            start = i
            line_number += 1
        elif ch == "\r":
            if i + 1 < n and text[i + 1] == "\n":
                yield text[start:i], line_number
                i += 2
                start = i
            else:
                yield text[start:i], line_number
                i += 1
                start = i
            line_number += 1
        else:
            i += 1
    if start < n:
        yield text[start:], line_number


# ---------------------------------------------------------------------------
# Document parsing
# ---------------------------------------------------------------------------

def parse_amfi_bytes(payload: bytes, *, expected_date: str | None = None,
                     require_any_valid_nav: bool = False) -> AmfiDocument:
    """Parse and validate an AMFI NAV-history CSV payload.

    ``expected_date`` (ISO ``YYYY-MM-DD``), when given, requires every data
    row to carry exactly that date.  ``require_any_valid_nav`` requires at
    least one record with a valid NAV (used when fetching fresh payloads so a
    structurally valid but empty/N.A. response never replaces good data).
    """
    try:
        text = payload.decode("utf-8-sig")
    except UnicodeDecodeError as exc:
        raise AmfiFormatError(f"payload is not valid UTF-8: {exc}") from exc

    physical = list(_iter_physical_lines(text))

    header_line: str | None = None
    header_number = 0
    for line, line_number in physical:
        if line.strip():
            header_line = line
            header_number = line_number
            break
    if header_line is None:
        raise AmfiFormatError("document contains no header line (blank payload)")

    layout = _parse_header(header_line)
    # Lowercased header cells in physical order, used to index data-row cells.
    header_cells = [c.strip().lower() for c in _drop_trailing_empty(
        header_line, _split_line(header_line))]
    index_of: dict[AmfiColumn, int] = {}
    for i, key in enumerate(header_cells):
        col = _HEADER_NAMES[key]
        if col not in index_of:
            index_of[col] = i

    entries: list[SourceEntry] = []
    records: list[AmfiRecord] = []
    invalid_nav_count = 0
    current_category = ""
    current_amc = ""
    current_category_line = ""
    current_amc_line = ""

    for line, line_number in physical:
        if line_number <= header_number:
            continue
        if not line.strip():
            entries.append(SourceEntry(SourceKind.BLANK, line, line_number))
            continue
        cells = _drop_trailing_empty(line, _split_line(line))
        if len(cells) == 1:
            if _looks_like_category(line):
                current_category = line.strip()
                current_category_line = line
                current_amc = ""
                current_amc_line = ""
                entries.append(SourceEntry(SourceKind.CATEGORY, line, line_number))
            else:
                current_amc = line.strip()
                current_amc_line = line
                entries.append(SourceEntry(SourceKind.AMC, line, line_number))
            continue
        if len(cells) != len(layout.columns):
            raise AmfiFormatError(
                f"line {line_number}: expected {len(layout.columns)} fields, "
                f"got {len(cells)}: {_snippet(line)!r}", line_number=line_number)

        def cell(col: AmfiColumn) -> str:
            return cells[index_of[col]].strip()

        code_token = cell(AmfiColumn.SCHEME_CODE)
        if not _CODE_RE.match(code_token):
            raise AmfiFormatError(
                f"line {line_number}: scheme code {code_token!r} is not numeric",
                line_number=line_number)
        scheme_code = int(code_token)
        scheme_name = cell(AmfiColumn.SCHEME_NAME)
        if not scheme_name:
            raise AmfiFormatError(
                f"line {line_number}: empty scheme name", line_number=line_number)
        iso_date = _parse_date_token(cell(AmfiColumn.DATE), line_number)
        if expected_date is not None and iso_date != expected_date:
            raise AmfiFormatError(
                f"line {line_number}: date {iso_date} does not match expected "
                f"{expected_date}", line_number=line_number)
        nav_raw = cell(AmfiColumn.NAV)
        nav = _parse_nav(nav_raw)
        if nav is None:
            invalid_nav_count += 1
        plan = cell(AmfiColumn.PLAN) if AmfiColumn.PLAN in index_of else ""
        option = cell(AmfiColumn.OPTION) if AmfiColumn.OPTION in index_of else ""
        record = AmfiRecord(
            scheme_code=scheme_code,
            scheme_name=scheme_name,
            plan=plan,
            option_type=option,
            isin_payout=cell(AmfiColumn.ISIN_PAYOUT),
            isin_reinvestment=cell(AmfiColumn.ISIN_REINVESTMENT),
            nav_raw=nav_raw,
            nav=nav,
            date=iso_date,
            raw_line=line,
            category=current_category,
            amc=current_amc,
            raw_category_line=current_category_line,
            raw_amc_line=current_amc_line,
            line_number=line_number,
            source_position=len(records),
        )
        records.append(record)
        entries.append(SourceEntry(SourceKind.DATA, line, line_number, record))

    if not records:
        raise AmfiFormatError(
            "document contains no data records (header/heading-only payload)",
            line_number=header_number)
    if require_any_valid_nav and not any(r.nav is not None for r in records):
        raise AmfiFormatError(
            "document contains no record with a valid NAV",
            line_number=header_number)

    return AmfiDocument(
        source_text=text,
        layout=layout,
        entries=tuple(entries),
        records=tuple(records),
        invalid_nav_count=invalid_nav_count,
    )


# ---------------------------------------------------------------------------
# Display-name classification and composition (Android parity)
# ---------------------------------------------------------------------------
#
# The two functions below must stay byte-for-byte consistent with the Android
# app's ``AmfiCsvParser.classifyPlan`` / ``classifyOption`` so that names
# stored in funds.db match what the app would derive on-device.  Composition
# happens at ingestion time only; raw CSV files are never rewritten.

def _classify_plan_token(value: str) -> str:
    lowered = value.lower()
    if "direct" in lowered:
        return "Direct"
    if "regular" in lowered:
        return "Regular"
    return "Other"


def _classify_option_token(value: str) -> str | None:
    lowered = value.lower()
    if ("idcw" in lowered or "dividend" in lowered
            or "income distribution" in lowered):
        return "IDCW"
    # Bonus before Growth: a Bonus plan of a fund whose name contains
    # "Growth" must never be stored as a Growth (total-return) plan.
    if "bonus" in lowered:
        return "Bonus"
    if "growth" in lowered:
        return "Growth"
    return None


_TRAILING_OPTION_RE = re.compile(r"(growth|idcw|bonus|dividend)( option)?$")


def _classify_trailing_option(scheme_name: str) -> str | None:
    lowered = scheme_name.strip().lower()
    if lowered.endswith("income distribution cum capital withdrawal"):
        return "IDCW"
    match = _TRAILING_OPTION_RE.search(lowered)
    if match is None:
        return None
    if match.group(1) == "growth":
        return "Growth"
    if match.group(1) == "bonus":
        return "Bonus"
    return "IDCW"


def classify_display_name(name: str) -> tuple[str, str]:
    """Classify ``(plan, option)`` from a scheme name alone.

    Mirrors Android ``AmfiCsvParser.classifyPlan("", name)`` and
    ``classifyOption("", name)`` exactly: the plan is matched by token
    presence (Direct before Regular), and the option by the trailing name
    segment first, then generic name tokens.
    """
    plan = _classify_plan_token(name)
    # Kotlin order: explicit token (empty here) -> trailing name segment ->
    # generic name tokens -> Other.
    option = (_classify_trailing_option(name)
              or _classify_option_token(name)
              or "Other")
    return plan, option


def _android_classify_plan(raw_plan: str, scheme_name: str) -> str:
    return _classify_plan_token(f"{raw_plan} {scheme_name}")


def _android_classify_option(raw_option: str, scheme_name: str) -> str:
    return (_classify_option_token(raw_option)
            or _classify_trailing_option(scheme_name)
            or _classify_option_token(scheme_name)
            or "Other")


def _recognized_plan(raw_plan: str) -> str | None:
    if not raw_plan:
        return None
    lowered = raw_plan.lower()
    if "direct" in lowered:
        return "Direct"
    if "regular" in lowered:
        return "Regular"
    return None


def _recognized_option(raw_option: str) -> str | None:
    if not raw_option:
        return None
    return _classify_option_token(raw_option)


# Trailing suffix peel patterns: delimiter (whitespace/hyphen, possibly
# repeated) attached to a suffix token, anchored at end of string.
_PLAN_SUFFIX_RE = re.compile(
    r"[\s\-]+((?:direct|regular)(?:[ \t]+plan)?)[ \t]*$", re.IGNORECASE)
_OPTION_SUFFIX_RE = re.compile(
    r"[\s\-]+(income distribution cum capital withdrawal"
    r"|growth|idcw|bonus|dividend)(?:[ \t]+option)?[ \t]*$", re.IGNORECASE)

_CANONICAL_PLAN = {"Direct": " - Direct Plan", "Regular": " - Regular Plan"}
_CANONICAL_OPTION = {"Growth": " - Growth Option", "IDCW": " - IDCW Option",
                     "Bonus": " - Bonus Option"}


def compose_scheme_display_name(scheme_name: str, plan: str = "", option: str = "",
                                *, warnings: list[str] | None = None) -> str:
    """Compose the canonical display name for a scheme.

    ``scheme_name`` is the raw (never display-composed) AMFI name; ``plan``
    and ``option`` are the raw Plan/Option field values (blank for legacy
    rows).  The result classifies, via :func:`classify_display_name`, to the
    same ``(plan, option)`` pair the Android app would derive from the raw
    fields.  Names that already classify correctly are returned unchanged.
    """
    if warnings is None:
        warnings = []
    original = scheme_name.strip()
    if not original:
        return ""

    explicit_plan = _recognized_plan(plan)
    target_plan = explicit_plan or _android_classify_plan(plan, original)
    explicit_option = _recognized_option(option)
    target_option = explicit_option or _android_classify_option(option, original)

    base_plan, base_option = classify_display_name(original)
    plan_changed = base_plan != target_plan
    option_changed = base_option != target_option
    if not plan_changed and not option_changed:
        return original

    # Repair: peel at most one trailing plan suffix and at most one trailing
    # option suffix (in either order), only while a non-empty core remains.
    core = original
    peeled_plan: str | None = None
    peeled_option: str | None = None
    for _ in range(2):
        if peeled_plan is None:
            match = _PLAN_SUFFIX_RE.search(core)
            if match:
                candidate = core[:match.start()].rstrip(" \t-")
                if candidate:
                    core = candidate
                    peeled_plan = match.group(1)
                    continue
        if peeled_option is None:
            match = _OPTION_SUFFIX_RE.search(core)
            if match:
                candidate = core[:match.start()].rstrip(" \t-")
                if candidate:
                    core = candidate
                    peeled_option = match.group(1)
                    continue
        break

    # A Regular target can never win while the name still says Direct:
    # never delete fund-name text to resolve it.
    if target_plan == "Regular" and "direct" in core.lower():
        warnings.append("unresolvable_plan_conflict")
        return original

    if peeled_plan is not None and _classify_plan_token(peeled_plan) != target_plan:
        warnings.append("plan_name_conflict")

    parts = [core]
    if target_plan in _CANONICAL_PLAN and (plan_changed or peeled_plan is not None):
        if _classify_plan_token(core) != target_plan:
            parts.append(_CANONICAL_PLAN[target_plan])
    if target_option in _CANONICAL_OPTION:
        parts.append(_CANONICAL_OPTION[target_option])
    result = "".join(parts)

    if classify_display_name(result) != (target_plan, target_option):
        warnings.append("display_name_parity_mismatch")
    return result


# ---------------------------------------------------------------------------
# Merge engine (policy B: prefer-incoming latest valid snapshot)
# ---------------------------------------------------------------------------

def _fold_effective(records: Sequence[AmfiRecord]) -> dict[tuple[int, str], AmfiRecord]:
    """Fold records by ``(scheme_code, ISO date)``.

    The effective record for a key is the *last* row with a valid NAV if any
    row for the key has one, otherwise the last row for the key.
    """
    effective: dict[tuple[int, str], AmfiRecord] = {}
    for record in records:
        key = (record.scheme_code, record.date)
        current = effective.get(key)
        if record.nav is not None:
            effective[key] = record
        elif current is None or current.nav is None:
            effective[key] = record
    return effective


def _semantic(record: AmfiRecord) -> tuple:
    """Semantic equality tuple for the change/replacement decision.

    Ignores formatting/precision-only differences.  Category/AMC are
    deliberately excluded: they are raw heading *context* around a row, not
    stored data (funds.db never keeps them), and the incompatible rewrite
    preserves the existing heading lines — so comparing them would make a
    second identical merge report phantom "category-only" replacements and
    violate the idempotency contract.  Heading context is still used for
    emission (run grouping of appends/additions and raw heading lines).
    """
    return (
        record.scheme_code,
        record.scheme_name.strip(),
        record.plan.strip(),
        record.option_type.strip(),
        _clean_isin(record.isin_payout),
        _clean_isin(record.isin_reinvestment),
        record.nav is not None,
        record.nav if record.nav is not None else None,
        record.date,
    )


_CANONICAL_PLAN_FROM_CLASS = {"Direct": "Direct Plan", "Regular": "Regular Plan"}
_CANONICAL_OPTION_FROM_CLASS = {"Growth": "Growth Option", "IDCW": "IDCW Option",
                                "Bonus": "Bonus Option"}


def _build_winner(existing_rec: AmfiRecord, incoming_rec: AmfiRecord,
                  target_columns: tuple[AmfiColumn, ...],
                  existing_columns: tuple[AmfiColumn, ...],
                  incoming_columns: tuple[AmfiColumn, ...]) -> AmfiRecord:
    """Build the field-wise winner for a changed key (incoming NAV valid)."""
    plan = incoming_rec.plan.strip() or existing_rec.plan.strip()
    option = incoming_rec.option_type.strip() or existing_rec.option_type.strip()
    isin_payout = _clean_isin(incoming_rec.isin_payout) \
        or _clean_isin(existing_rec.isin_payout) or ""
    isin_reinvestment = _clean_isin(incoming_rec.isin_reinvestment) \
        or _clean_isin(existing_rec.isin_reinvestment) or ""
    category = incoming_rec.category.strip() or existing_rec.category.strip()
    amc = incoming_rec.amc.strip() or existing_rec.amc.strip()

    if AmfiColumn.PLAN in target_columns:
        # Canonical fallback from the legacy side's raw name when the merged
        # plan/option is still blank (Plan/Option target only).
        legacy_name = None
        if AmfiColumn.PLAN not in incoming_columns:
            legacy_name = incoming_rec.scheme_name
        elif AmfiColumn.PLAN not in existing_columns:
            legacy_name = existing_rec.scheme_name
        if legacy_name:
            legacy_plan, legacy_option = classify_display_name(legacy_name)
            if not plan:
                plan = _CANONICAL_PLAN_FROM_CLASS.get(legacy_plan, "")
            if not option:
                option = _CANONICAL_OPTION_FROM_CLASS.get(legacy_option, "")

    return AmfiRecord(
        scheme_code=incoming_rec.scheme_code,
        scheme_name=incoming_rec.scheme_name,
        plan=plan,
        option_type=option,
        isin_payout=isin_payout,
        isin_reinvestment=isin_reinvestment,
        nav_raw=incoming_rec.nav_raw,
        nav=incoming_rec.nav,
        date=incoming_rec.date,
        # keep the incoming raw line so Repurchase/Sale values can be
        # extracted when both layouts carry the pair
        raw_line=incoming_rec.raw_line,
        category=category,
        amc=amc,
        raw_category_line=incoming_rec.raw_category_line
        or existing_rec.raw_category_line,
        raw_amc_line=incoming_rec.raw_amc_line or existing_rec.raw_amc_line,
        line_number=incoming_rec.line_number,
        source_position=incoming_rec.source_position,
    )


def _raw_cell(record: AmfiRecord, origin_columns: tuple[AmfiColumn, ...],
              column: AmfiColumn) -> str:
    """Extract a raw cell (Repurchase/Sale) from the record's raw line."""
    if not record.raw_line:
        return ""
    cells = _drop_trailing_empty(record.raw_line, record.raw_line.split(";"))
    try:
        idx = origin_columns.index(column)
    except ValueError:
        return ""
    if idx >= len(cells):
        return ""
    return cells[idx].strip()


def _serialize_record(record: AmfiRecord,
                      origin_columns: tuple[AmfiColumn, ...],
                      target_columns: tuple[AmfiColumn, ...]) -> str:
    """Field-serialize a record under the target layout columns."""
    fields: list[str] = []
    for column in target_columns:
        if column is AmfiColumn.SCHEME_CODE:
            value = str(record.scheme_code)
        elif column is AmfiColumn.SCHEME_NAME:
            value = record.scheme_name
        elif column is AmfiColumn.PLAN:
            value = record.plan
        elif column is AmfiColumn.OPTION:
            value = record.option_type
        elif column is AmfiColumn.ISIN_PAYOUT:
            value = record.isin_payout
        elif column is AmfiColumn.ISIN_REINVESTMENT:
            value = record.isin_reinvestment
        elif column is AmfiColumn.NAV:
            value = record.nav_raw
        elif column is AmfiColumn.REPURCHASE_PRICE:
            value = _raw_cell(record, origin_columns, column)
        elif column is AmfiColumn.SALE_PRICE:
            value = _raw_cell(record, origin_columns, column)
        elif column is AmfiColumn.DATE:
            value = _emit_date(record.date)
        else:  # pragma: no cover - exhaustive
            raise AmfiFormatError(f"cannot serialize column {column}")
        for ch in (";", "\r", "\n"):
            if ch in value:
                raise AmfiFormatError(
                    f"serialized field value {value!r} contains forbidden "
                    f"character {ch!r}")
        fields.append(value)
    return ";".join(fields)


def _block_newline(source_text: str) -> str:
    """The document's dominant line terminator, from its first line break."""
    for i, ch in enumerate(source_text):
        if ch == "\r":
            return "\r\n" if source_text[i:i + 2] == "\r\n" else "\n"
        if ch == "\n":
            return "\n"
    return "\n"


def _append_compatible(existing: AmfiDocument, incoming: AmfiDocument,
                       changed: dict[tuple[int, str], tuple[str, AmfiRecord]]) -> str:
    newline = _block_newline(existing.source_text)
    prefix = existing.source_text
    if prefix and not prefix.endswith(("\n", "\r")):
        prefix += newline

    ordered = sorted(changed.items(), key=lambda item: item[1][1].source_position)
    blocks: list[str] = []
    run: list[tuple[str, AmfiRecord]] = []
    run_context: tuple[str, str] | None = None

    def flush_run():
        if not run:
            return
        first = run[0][1]
        lines = [""]
        if first.raw_category_line:
            lines.append(first.raw_category_line)
            lines.append("")
        if first.raw_amc_line:
            lines.append(first.raw_amc_line)
        for _kind, record in run:
            if _kind == "add":
                lines.append(record.raw_line)
            else:
                # winners are always field-serialized, never raw passthrough
                lines.append(_serialize_record(
                    record, incoming.layout.columns, existing.layout.columns))
        blocks.append(newline.join(lines))
        run.clear()

    for _key, (kind, record) in ordered:
        context = (record.category.strip(), record.amc.strip())
        if run and context != run_context:
            flush_run()
        run.append((kind, record))
        run_context = context
    flush_run()
    return prefix + newline.join(blocks) + newline


def _rewrite_incompatible(existing: AmfiDocument, incoming: AmfiDocument,
                          changed: dict[tuple[int, str], tuple[str, AmfiRecord]],
                          target: AmfiLayout) -> str:
    lines: list[str] = [target.header]
    emitted: set[tuple[int, str]] = set()
    for entry in existing.entries:
        if entry.kind is SourceKind.DATA:
            record = entry.record
            assert record is not None
            key = (record.scheme_code, record.date)
            if key in changed:
                if key not in emitted:
                    emitted.add(key)
                    _kind, winner = changed[key]
                    # changed keys always emit the field-serialized winner;
                    # later duplicate rows of the key are suppressed
                    lines.append(_serialize_record(
                        winner, incoming.layout.columns, target.columns))
            elif existing.layout.columns == target.columns:
                lines.append(record.raw_line)
            else:
                lines.append(_serialize_record(
                    record, existing.layout.columns, target.columns))
        else:
            lines.append(entry.raw_line)

    additions = sorted(
        ((k, v) for k, (kind, v) in changed.items() if kind == "add"),
        key=lambda item: item[1].source_position)
    if additions:
        run: list[AmfiRecord] = []
        run_context: tuple[str, str] | None = None

        def flush():
            if not run:
                return
            first = run[0]
            lines.append("")
            if first.raw_category_line:
                lines.append(first.raw_category_line)
                lines.append("")
            if first.raw_amc_line:
                lines.append(first.raw_amc_line)
            for record in run:
                if incoming.layout.columns == target.columns:
                    lines.append(record.raw_line)
                else:
                    lines.append(_serialize_record(
                        record, incoming.layout.columns, target.columns))
            run.clear()

        for _key, record in additions:
            context = (record.category.strip(), record.amc.strip())
            if run and context != run_context:
                flush()
            run.append(record)
            run_context = context
        flush()

    while lines and lines[-1].strip() == "":
        lines.pop()
    return "\n".join(lines) + "\n"


def merge_amfi_documents(existing: AmfiDocument,
                         incoming: AmfiDocument) -> MergeResult | None:
    """Merge two documents of the same publication date set.

    Policy B (prefer incoming latest valid snapshot):

    * per ``(scheme_code, date)`` key the incoming effective record wins
      field-wise when its NAV is valid (blank incoming fields fall back to
      the existing values, ISIN placeholders are cleaned, never cross-copied);
    * category/AMC headings are raw context, not stored data: differences in
      them never trigger a write (see :func:`_semantic`);
    * an incoming invalid NAV never overwrites a stored value;
    * keys absent from the incoming document are retained unchanged;
    * semantically equal results produce no output (``None``), so re-running
      the merge is idempotent.
    """
    effective_existing = _fold_effective(existing.records)
    effective_incoming = _fold_effective(incoming.records)

    compatible = existing.layout.columns == incoming.layout.columns
    existing_plan = AmfiColumn.PLAN in existing.layout.columns
    incoming_plan = AmfiColumn.PLAN in incoming.layout.columns
    if compatible:
        target = existing.layout
    elif incoming_plan and not existing_plan:
        target = incoming.layout
    else:
        # existing is Plan/Option (incoming legacy), or both legacy:
        # the existing layout is authoritative.
        target = existing.layout

    changed: dict[tuple[int, str], tuple[str, AmfiRecord]] = {}
    added = replaced = upgraded = 0
    for key, incoming_rec in effective_incoming.items():
        existing_rec = effective_existing.get(key)
        if existing_rec is None:
            changed[key] = ("add", incoming_rec)
            added += 1
            continue
        if incoming_rec.nav is None:
            # never downgrade a stored value to an invalid token
            continue
        winner = _build_winner(existing_rec, incoming_rec, target.columns,
                               existing.layout.columns, incoming.layout.columns)
        if _semantic(winner) == _semantic(existing_rec):
            continue
        if existing_rec.nav is not None:
            replaced += 1
            changed[key] = ("replace", winner)
        else:
            upgraded += 1
            changed[key] = ("upgrade", winner)

    if not changed:
        return None

    if compatible:
        updated_text = _append_compatible(existing, incoming, changed)
    else:
        updated_text = _rewrite_incompatible(existing, incoming, changed, target)

    return MergeResult(
        updated_text=updated_text,
        added_count=added,
        replaced_count=replaced,
        upgraded_count=upgraded,
        updated_count=replaced + upgraded,
    )
