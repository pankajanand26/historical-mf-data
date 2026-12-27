"""Tests for the shared AMFI CSV parser (issue #34)."""

import unittest
from pathlib import Path

from amfi.amfi_csv import (
    AmfiColumn,
    AmfiDocument,
    AmfiFormatError,
    AmfiLayout,
    parse_amfi_bytes,
)

FIXTURES = Path(__file__).resolve().parent / "fixtures"

LEGACY_COLUMNS = (
    AmfiColumn.SCHEME_CODE,
    AmfiColumn.SCHEME_NAME,
    AmfiColumn.ISIN_PAYOUT,
    AmfiColumn.ISIN_REINVESTMENT,
    AmfiColumn.NAV,
    AmfiColumn.REPURCHASE_PRICE,
    AmfiColumn.SALE_PRICE,
    AmfiColumn.DATE,
)
PLAN_COLUMNS = (
    AmfiColumn.SCHEME_CODE,
    AmfiColumn.SCHEME_NAME,
    AmfiColumn.PLAN,
    AmfiColumn.OPTION,
    AmfiColumn.ISIN_PAYOUT,
    AmfiColumn.ISIN_REINVESTMENT,
    AmfiColumn.NAV,
    AmfiColumn.DATE,
)

LEGACY_HEADER = (
    "Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
    "ISIN Div Reinvestment;Net Asset Value;Repurchase Price;Sale Price;Date"
)


def legacy_doc() -> AmfiDocument:
    return parse_amfi_bytes((FIXTURES / "legacy.csv").read_bytes())


class TestHeaderParsing(unittest.TestCase):
    def test_legacy_header(self):
        doc = legacy_doc()
        self.assertEqual(doc.layout.columns, LEGACY_COLUMNS)
        self.assertEqual(doc.layout.header, LEGACY_HEADER)

    def test_plan_scheme_name_header(self):
        doc = parse_amfi_bytes((FIXTURES / "plan_scheme_name.csv").read_bytes())
        self.assertEqual(doc.layout.columns, PLAN_COLUMNS)
        self.assertEqual(
            doc.layout.header,
            "Scheme Code;Scheme Name;Plan;Option;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date",
        )

    def test_plan_nav_name_header_maps_to_scheme_name(self):
        doc = parse_amfi_bytes((FIXTURES / "plan_nav_name.csv").read_bytes())
        self.assertEqual(doc.layout.columns, PLAN_COLUMNS)
        self.assertIn(AmfiColumn.SCHEME_NAME, doc.layout.columns)
        records = {r.scheme_code: r for r in doc.records}
        self.assertEqual(records[129310].scheme_name,
                         "ICICI Prudential Dividend Yield Equity Fund Growth Option")

    def test_legacy_without_repurchase_pair(self):
        doc = parse_amfi_bytes((FIXTURES / "legacy_no_repurchase.csv").read_bytes())
        self.assertEqual(doc.layout.columns, (
            AmfiColumn.SCHEME_CODE, AmfiColumn.SCHEME_NAME, AmfiColumn.ISIN_PAYOUT,
            AmfiColumn.ISIN_REINVESTMENT, AmfiColumn.NAV, AmfiColumn.DATE,
        ))

    def test_reordered_columns_mapped_by_name(self):
        payload = (
            "Date;Net Asset Value;Scheme Code;Scheme Name;ISIN Div Reinvestment;"
            "ISIN Div Payout/ISIN Growth\n"
            "18-Aug-2026;23.07;148921;Test Fund;;INF209KB1Y49\n"
        ).encode()
        doc = parse_amfi_bytes(payload)
        self.assertEqual(doc.layout.columns, (
            AmfiColumn.DATE, AmfiColumn.NAV, AmfiColumn.SCHEME_CODE,
            AmfiColumn.SCHEME_NAME, AmfiColumn.ISIN_REINVESTMENT,
            AmfiColumn.ISIN_PAYOUT,
        ))
        rec = doc.records[0]
        self.assertEqual(rec.scheme_code, 148921)
        self.assertEqual(rec.nav, 23.07)
        self.assertEqual(rec.isin_payout, "INF209KB1Y49")
        self.assertEqual(rec.isin_reinvestment, "")

    def test_header_case_insensitive_and_whitespace_padded(self):
        payload = " scheme code ; SCHEME NAME ; ISIN DIV PAYOUT/ISIN GROWTH ; " \
                  "ISIN DIV REINVESTMENT ; NET ASSET VALUE ; DATE \n" \
                  "148921;Test Fund;INF1;;1.0;18-Aug-2026\n".encode()
        doc = parse_amfi_bytes(payload)
        self.assertEqual(doc.layout.columns, (
            AmfiColumn.SCHEME_CODE, AmfiColumn.SCHEME_NAME, AmfiColumn.ISIN_PAYOUT,
            AmfiColumn.ISIN_REINVESTMENT, AmfiColumn.NAV, AmfiColumn.DATE,
        ))

    def _assert_header_error(self, header_line: str):
        payload = (header_line + "\n148921;Test;INF1;;1.0;18-Aug-2026\n").encode()
        with self.assertRaises(AmfiFormatError) as ctx:
            parse_amfi_bytes(payload)
        self.assertEqual(ctx.exception.line_number, 1)

    def test_unknown_column_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;Bogus Column;ISIN Div Reinvestment;"
            "Net Asset Value;Date")

    def test_missing_scheme_code_rejected(self):
        self._assert_header_error(
            "Scheme Name;ISIN Div Payout/ISIN Growth;ISIN Div Reinvestment;"
            "Net Asset Value;Date")

    def test_missing_nav_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Date")

    def test_missing_name_rejected(self):
        self._assert_header_error(
            "Scheme Code;ISIN Div Payout/ISIN Growth;ISIN Div Reinvestment;"
            "Net Asset Value;Date")

    def test_missing_date_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value")

    def test_duplicate_column_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;Scheme Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")

    def test_ambiguous_both_name_columns_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;NAV Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")

    def test_plan_without_option_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;Plan;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")

    def test_option_without_plan_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;Option;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")

    def test_repurchase_without_sale_rejected(self):
        self._assert_header_error(
            "Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Repurchase Price;Date")


class TestSourceStructure(unittest.TestCase):
    def test_entries_kinds_and_line_numbers(self):
        doc = legacy_doc()
        kinds = [e.kind for e in doc.entries]
        # header line is not an entry; line 2 blank, line 3 category,
        # lines 4-5 blank, line 6 AMC, then data.
        self.assertEqual(kinds[0], "BLANK")
        self.assertEqual(kinds[1], "CATEGORY")
        self.assertEqual(kinds[4], "AMC")
        by_line = {e.line_number: e for e in doc.entries}
        self.assertEqual(by_line[3].raw_line,
                         "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )")
        self.assertEqual(by_line[6].raw_line, "Aditya Birla Sun Life Mutual Fund")
        self.assertEqual(by_line[7].kind, "DATA")
        self.assertEqual(by_line[7].record.scheme_code, 148921)

    def test_records_carry_heading_context(self):
        doc = legacy_doc()
        rec = doc.records[0]
        self.assertEqual(rec.category, "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )")
        self.assertEqual(rec.amc, "Aditya Birla Sun Life Mutual Fund")
        self.assertEqual(rec.raw_category_line,
                         "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )")
        self.assertEqual(rec.raw_amc_line, "Aditya Birla Sun Life Mutual Fund")
        axis = [r for r in doc.records if r.scheme_code == 149383][0]
        self.assertEqual(axis.amc, "Axis Mutual Fund")

    def test_raw_line_has_no_terminator_and_source_position(self):
        doc = legacy_doc()
        rec = doc.records[0]
        self.assertEqual(
            rec.raw_line,
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;"
            "INF209KB1Y49;;23.07;;;18-Aug-2026")
        self.assertEqual(rec.line_number, 7)
        self.assertEqual(rec.source_position, 0)
        self.assertEqual(doc.records[1].source_position, 1)

    def test_scheme_name_is_raw_trimmed_never_composed(self):
        doc = legacy_doc()
        rec = doc.records[0]
        self.assertEqual(rec.scheme_name,
                         "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth")

    def test_option_blank_for_legacy(self):
        doc = legacy_doc()
        self.assertEqual(doc.records[0].option_type, "")
        self.assertEqual(doc.records[0].plan, "")

    def test_plan_fields_trimmed(self):
        doc = parse_amfi_bytes((FIXTURES / "plan_scheme_name.csv").read_bytes())
        rec = [r for r in doc.records if r.scheme_code == 120550][0]
        self.assertEqual(rec.plan, "Direct Plan")
        self.assertEqual(rec.option_type, "Monthly IDCW")


class TestEncodingAndLineEndings(unittest.TestCase):
    ROW = "148921;Test Fund;INF209KB1Y49;;23.07;18-Aug-2026"
    HDR = ("Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
           "ISIN Div Reinvestment;Net Asset Value;Date")

    def test_bom_stripped_and_source_text_preserved(self):
        payload = ("﻿" + self.HDR + "\r\n148921;Test Fund;INF1;;23.07;18-Aug-2026\r\n").encode("utf-8")
        doc = parse_amfi_bytes(payload)
        self.assertFalse(doc.source_text.startswith("﻿"))
        self.assertEqual(doc.source_text,
                         self.HDR + "\r\n148921;Test Fund;INF1;;23.07;18-Aug-2026\r\n")
        self.assertEqual(doc.layout.header, self.HDR)
        self.assertEqual(doc.records[0].raw_line,
                         "148921;Test Fund;INF1;;23.07;18-Aug-2026")

    def test_crlf_lf_cr_all_accepted(self):
        for term in ("\r\n", "\n", "\r"):
            payload = (self.HDR + term + self.ROW + term).encode()
            doc = parse_amfi_bytes(payload)
            self.assertEqual(len(doc.records), 1)
            self.assertEqual(doc.records[0].raw_line, self.ROW)

    def test_mixed_terminators_preserved(self):
        payload = (self.HDR + "\n" + self.ROW + "\r\n").encode()
        doc = parse_amfi_bytes(payload)
        self.assertEqual(doc.source_text, self.HDR + "\n" + self.ROW + "\r\n")

    def test_invalid_utf8_rejected(self):
        payload = (self.HDR + "\n148921;Bad \xff\xfe;INF1;;1.0;18-Aug-2026\n").encode("latin-1")
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes(payload)

    def test_empty_payload_rejected(self):
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes(b"")
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes(b"\n\n")

    def test_header_only_rejected(self):
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes((self.HDR + "\n").encode())

    def test_headings_only_rejected(self):
        payload = (self.HDR + "\n\nOpen Ended Schemes ( Growth )\n\nSome Fund\n").encode()
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes(payload)

    def test_trailing_semicolon_dropped_when_exactly_one_extra_empty(self):
        row = "148921;Test Fund;INF1;;23.07;18-Aug-2026;"
        doc = parse_amfi_bytes((self.HDR + "\n" + row + "\n").encode())
        self.assertEqual(len(doc.records), 1)
        self.assertEqual(doc.records[0].nav, 23.07)

    def test_extra_nonempty_field_rejected_with_line_number(self):
        row = "148921;Test Fund;INF1;;23.07;18-Aug-2026;extra"
        with self.assertRaises(AmfiFormatError) as ctx:
            parse_amfi_bytes((self.HDR + "\n" + row + "\n").encode())
        self.assertEqual(ctx.exception.line_number, 2)
        self.assertIn("148921", str(ctx.exception))

    def test_two_trailing_empty_fields_rejected(self):
        row = "148921;Test Fund;INF1;;23.07;18-Aug-2026;;"
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes((self.HDR + "\n" + row + "\n").encode())


class TestDates(unittest.TestCase):
    HDR = ("Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
           "ISIN Div Reinvestment;Net Asset Value;Date")

    def _doc(self, date_token: str):
        payload = (self.HDR + "\n148921;Test Fund;INF1;;1.0;" + date_token + "\n").encode()
        return parse_amfi_bytes(payload)

    def test_valid_date_parsed_to_iso(self):
        self.assertEqual(self._doc("18-Aug-2026").records[0].date, "2026-08-18")
        self.assertEqual(self._doc("01-Apr-2006").records[0].date, "2006-04-01")

    def test_invalid_month_token_rejected(self):
        for bad in ("18-Xyz-2026", "18-August-2026", "18-2026-08", "2026-08-18",
                    "8-Aug-2026", "18/Aug/2026", ""):
            with self.assertRaises(AmfiFormatError, msg=bad):
                self._doc(bad)

    def test_invalid_calendar_date_rejected(self):
        for bad in ("31-Feb-2026", "00-Aug-2026", "32-Aug-2026"):
            with self.assertRaises(AmfiFormatError, msg=bad):
                self._doc(bad)

    def test_locale_independent_month_names(self):
        # Explicit English month table: works regardless of locale, including
        # uppercase/lowercase three-letter spellings.
        self.assertEqual(self._doc("18-aug-2026").records[0].date, "2026-08-18")
        self.assertEqual(self._doc("18-AUG-2026").records[0].date, "2026-08-18")

    def test_expected_date_mismatch_rejected_with_line(self):
        with self.assertRaises(AmfiFormatError) as ctx:
            parse_amfi_bytes(
                (self.HDR + "\n148921;Test Fund;INF1;;1.0;18-Aug-2026\n").encode(),
                expected_date="2026-08-19")
        self.assertEqual(ctx.exception.line_number, 2)

    def test_expected_date_match_accepted(self):
        doc = parse_amfi_bytes(
            (self.HDR + "\n148921;Test Fund;INF1;;1.0;18-Aug-2026\n").encode(),
            expected_date="2026-08-18")
        self.assertEqual(len(doc.records), 1)

    def test_multiple_dates_allowed_without_expected(self):
        payload = (self.HDR + "\n148921;A;INF1;;1.0;18-Aug-2026\n"
                   "148921;A;INF1;;2.0;19-Aug-2026\n").encode()
        doc = parse_amfi_bytes(payload)
        self.assertEqual([r.date for r in doc.records], ["2026-08-18", "2026-08-19"])


class TestNavValidation(unittest.TestCase):
    def test_invalid_tokens_retained_as_rows(self):
        doc = parse_amfi_bytes((FIXTURES / "invalid_navs.csv").read_bytes())
        by_code = {r.scheme_code: r for r in doc.records}
        invalid = [900001, 900002, 900003, 900004, 900005, 900006, 900007,
                   900008, 900009, 900010, 900011, 900013]
        for code in invalid:
            self.assertIsNone(by_code[code].nav, code)
        # comma-thousands rescue is unambiguous
        self.assertEqual(by_code[900012].nav, 1000.0)
        self.assertEqual(by_code[900012].nav_raw, "1,000.0000")
        self.assertEqual(by_code[900014].nav, 55.1234)
        self.assertEqual(doc.invalid_nav_count, len(invalid))
        self.assertEqual(len(doc.records), 14)

    def test_invalid_rows_keep_metadata(self):
        doc = parse_amfi_bytes((FIXTURES / "invalid_navs.csv").read_bytes())
        rec = [r for r in doc.records if r.scheme_code == 900001][0]
        self.assertEqual(rec.nav_raw, "N.A.")
        self.assertEqual(rec.date, "2026-08-17")
        self.assertEqual(rec.scheme_name, "Test Scheme N.A.")
        self.assertEqual(rec.isin_payout, "INF001AAA001")
        self.assertEqual(rec.category, "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )")
        self.assertEqual(rec.amc, "Test Mutual Fund")

    def test_isin_placeholders_preserved_trimmed(self):
        payload = ("Scheme Code;Scheme Name;Plan;Option;ISIN Div Payout/ISIN Growth;"
                   "ISIN Div Reinvestment;Net Asset Value;Date\n"
                   "148921;Test Fund;Direct Plan;Growth; - ;NA;1.0;18-Aug-2026\n").encode()
        doc = parse_amfi_bytes(payload)
        rec = doc.records[0]
        self.assertEqual(rec.isin_payout, "-")
        self.assertEqual(rec.isin_reinvestment, "NA")

    def test_require_any_valid_nav(self):
        # Full fixture has valid rows (plain + comma-rescued): accepted.
        doc = parse_amfi_bytes((FIXTURES / "invalid_navs.csv").read_bytes(),
                               require_any_valid_nav=True)
        self.assertEqual(doc.invalid_nav_count, 12)
        # Remove both valid rows (900014 plain and 900012 comma-rescued) -> all invalid
        payload = (FIXTURES / "invalid_navs.csv").read_bytes().replace(
            b"900014;Test Scheme Valid;INF001AAA014;;55.1234;;;17-Aug-2026\n", b"").replace(
            b"900012;Test Scheme Comma;INF001AAA012;;1,000.0000;;;17-Aug-2026\n", b"")
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes(payload, require_any_valid_nav=True)


class TestDataRowValidation(unittest.TestCase):
    HDR = ("Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
           "ISIN Div Reinvestment;Net Asset Value;Date")

    def test_non_numeric_scheme_code_rejected(self):
        with self.assertRaises(AmfiFormatError) as ctx:
            parse_amfi_bytes(
                (self.HDR + "\n14a921;Test;INF1;;1.0;18-Aug-2026\n").encode())
        self.assertEqual(ctx.exception.line_number, 2)

    def test_empty_scheme_name_rejected(self):
        with self.assertRaises(AmfiFormatError):
            parse_amfi_bytes(
                (self.HDR + "\n148921;  ;INF1;;1.0;18-Aug-2026\n").encode())

    def test_fields_are_trimmed(self):
        payload = (self.HDR + "\n 148921 ; Test Fund ; INF1 ; ; 23.07 ; 18-Aug-2026 \n").encode()
        rec = parse_amfi_bytes(payload).records[0]
        self.assertEqual(rec.scheme_name, "Test Fund")
        self.assertEqual(rec.nav_raw, "23.07")
        self.assertEqual(rec.isin_payout, "INF1")

    def test_error_snippet_is_bounded(self):
        long_name = "X" * 500
        with self.assertRaises(AmfiFormatError) as ctx:
            parse_amfi_bytes(
                (self.HDR + "\n148921;" + long_name + ";INF1;;1.0;18-Xxx-2026\n").encode())
        self.assertLessEqual(len(str(ctx.exception)), 200)


class TestEmitterHelpers(unittest.TestCase):
    def test_iso_to_english_date_emission(self):
        from amfi.amfi_csv import _emit_date
        self.assertEqual(_emit_date("2026-08-18"), "18-Aug-2026")
        self.assertEqual(_emit_date("2006-04-01"), "01-Apr-2006")
        self.assertEqual(_emit_date("2026-12-05"), "05-Dec-2026")

    def test_emitter_rejects_bad_values(self):
        from amfi.amfi_csv import _emit_date
        with self.assertRaises(ValueError):
            _emit_date("not-a-date")


if __name__ == "__main__":
    unittest.main()
