"""Tests for the policy-B (prefer-incoming) merge engine (issue #29/#34)."""

import unittest

from amfi.amfi_csv import AmfiFormatError, merge_amfi_documents, parse_amfi_bytes

PLAN_HDR = ("Scheme Code;Scheme Name;Plan;Option;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")
NAV_HDR = ("Scheme Code;NAV Name;Plan;Option;ISIN Div Payout/ISIN Growth;"
           "ISIN Div Reinvestment;Net Asset Value;Date")
LEG_HDR = ("Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
           "ISIN Div Reinvestment;Net Asset Value;Repurchase Price;Sale Price;Date")
LEG6_HDR = ("Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")

CAT = "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )"
AMC = "Test Mutual Fund"


def plan_payload(rows, header=PLAN_HDR, date_token="21-Dec-2026", headings=True):
    parts = [header, ""]
    if headings:
        parts += [CAT, "", "", AMC]
    parts += rows
    return ("\n".join(parts) + "\n").encode()


def leg_payload(rows, header=LEG_HDR, headings=True):
    parts = [header, ""]
    if headings:
        parts += [CAT, "", "", AMC]
    parts += rows
    return ("\n".join(parts) + "\n").encode()


class CompatibleMergeBase(unittest.TestCase):
    """Both documents share the Plan/Option column layout."""

    def make_existing(self):
        return parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.42;21-Dec-2026",
            "148919;Aditya Birla Sun Life Multi-Cap Fund;Regular Plan;IDCW Payout;INF209KB1Y31;;17.90;21-Dec-2026",
        ]))


class TestPolicyBMerge(CompatibleMergeBase):
    def test_valid_nav_change_is_replacement(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.99;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertIsNotNone(result)
        self.assertEqual(result.added_count, 0)
        self.assertEqual(result.replaced_count, 1)
        self.assertEqual(result.upgraded_count, 0)
        self.assertEqual(result.updated_count, 1)
        # existing prefix preserved exactly; replacement appended serialized
        self.assertTrue(result.updated_text.startswith(existing.source_text))
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;"
            "INF209KB1Y49;;23.99;21-Dec-2026", result.updated_text)

    def test_formatting_only_difference_writes_nothing(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.4200;21-Dec-2026",
        ]))
        self.assertIsNone(merge_amfi_documents(existing, incoming))

    def test_name_change_is_replacement(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund Direct;Direct Plan;GROWTH;INF209KB1Y49;;23.42;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)

    def test_plan_and_option_change_is_replacement(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Regular Plan;IDCW;INF209KB1Y49;;23.42;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        self.assertIn("148921;Aditya Birla Sun Life Multi-Cap Fund;Regular Plan;IDCW;",
                      result.updated_text)

    def test_isin_change_is_replacement(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;INF209KB1Z99;23.42;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        self.assertIn("INF209KB1Z99", result.updated_text)

    def test_blank_incoming_fields_fall_back_to_existing(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;;;;;23.99;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        # plan/option/ISINs fall back to the existing row's values
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;"
            "INF209KB1Y49;;23.99;21-Dec-2026", result.updated_text)

    def test_isin_placeholder_cleaned_and_falls_back(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;-;NA;23.99;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        # '-'/'NA' placeholders never erase the existing real ISINs and are
        # cleaned to empty in the winner only if no existing value exists
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;"
            "INF209KB1Y49;;23.99;21-Dec-2026", result.updated_text)

    def test_placeholder_vs_placeholder_is_not_a_change(self):
        existing = parse_amfi_bytes(plan_payload([
            "148921;Foo Fund;Direct Plan;GROWTH;-;;23.42;21-Dec-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Foo Fund;Direct Plan;GROWTH;NA;;23.42;21-Dec-2026",
        ]))
        self.assertIsNone(merge_amfi_documents(existing, incoming))

    def test_incoming_invalid_nav_never_overwrites_valid(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;N.A.;21-Dec-2026",
        ]))
        self.assertIsNone(merge_amfi_documents(existing, incoming))

    def test_old_only_keys_retained(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.99;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        # 148919 exists only in existing: retained verbatim
        self.assertIn(
            "148919;Aditya Birla Sun Life Multi-Cap Fund;Regular Plan;IDCW Payout;"
            "INF209KB1Y31;;17.90;21-Dec-2026", result.updated_text)
        self.assertEqual(result.added_count, 0)

    def test_addition_uses_raw_passthrough(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "122639;Test Late Fund Two;Direct Plan;Growth;INF001BBB003;;20.20;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.added_count, 1)
        self.assertEqual(result.replaced_count, 0)
        self.assertIn(
            "122639;Test Late Fund Two;Direct Plan;Growth;INF001BBB003;;20.20;21-Dec-2026",
            result.updated_text)

    def test_addition_with_invalid_nav_still_added(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "122640;Test Late Fund;Direct Plan;Growth;INF001BBB001;;N.A.;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.added_count, 1)
        self.assertIn("122640;Test Late Fund;Direct Plan;Growth;INF001BBB001;;N.A.;21-Dec-2026",
                      result.updated_text)

    def test_replacement_row_is_field_serialized_not_raw(self):
        existing = self.make_existing()
        # incoming raw cells carry padding whitespace; the serialized winner
        # must use trimmed values, so the raw line never appears verbatim
        incoming = parse_amfi_bytes(plan_payload([
            " 148921 ; Aditya Birla Sun Life Multi-Cap Fund ; Direct Plan ; GROWTH ; INF209KB1Y49 ; ; 23.99 ; 21-Dec-2026 ",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;"
            "INF209KB1Y49;;23.99;21-Dec-2026", result.updated_text)
        self.assertNotIn(" 148921 ;", result.updated_text)

    def test_category_or_amc_drift_causes_no_change(self):
        # category/AMC headings are raw context (not stored in funds.db):
        # drift in them must not trigger a write (compatible layouts)
        existing = self.make_existing()
        other_cat = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )".encode()
        payload = plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.42;21-Dec-2026",
        ]).replace(CAT.encode(), other_cat)
        incoming = parse_amfi_bytes(payload)
        self.assertIsNone(merge_amfi_documents(existing, incoming))

    def test_duplicate_keys_fold_to_last_valid(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.42;21-Dec-2026",
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;99.99;21-Dec-2026",
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;N.A.;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        # effective incoming NAV is 99.99 (last valid row; trailing N.A. ignored)
        self.assertEqual(result.replaced_count, 1)
        self.assertIn("INF209KB1Y49;;99.99;21-Dec-2026", result.updated_text)
        self.assertNotIn("N.A.", result.updated_text)

    def test_existing_duplicate_keys_folded_for_comparison(self):
        # existing contains a stale duplicate with a different NAV; the
        # folded effective record (last valid) is what incoming is compared to
        existing = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.42;21-Dec-2026",
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.50;21-Dec-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.50;21-Dec-2026",
        ]))
        self.assertIsNone(merge_amfi_documents(existing, incoming))

    def test_upgrade_invalid_existing_to_valid_incoming(self):
        from pathlib import Path
        fixtures = Path(__file__).resolve().parent / "fixtures"
        existing = parse_amfi_bytes((fixtures / "late_initial.csv").read_bytes())
        incoming = parse_amfi_bytes((fixtures / "late_complete.csv").read_bytes())
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.added_count, 1)      # 122639 new
        self.assertEqual(result.upgraded_count, 1)   # 122640 N.A. -> 11.75
        self.assertEqual(result.replaced_count, 0)   # 148595 identical
        self.assertEqual(result.updated_count, 1)
        self.assertIn("122640;Test Late Fund;Direct Plan;Growth;INF001BBB001;;11.75;21-Dec-2026",
                      result.updated_text)
        self.assertIn("122639;Test Late Fund Two;Direct Plan;Growth;INF001BBB003;;20.20;21-Dec-2026",
                      result.updated_text)

    def test_counts_updated_equals_replaced_plus_upgraded(self):
        existing = parse_amfi_bytes(plan_payload([
            "148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026",
            "148922;B;Direct Plan;GROWTH;INF2;;N.A.;21-Dec-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "148921;A;Direct Plan;GROWTH;INF1;;23.99;21-Dec-2026",
            "148922;B;Direct Plan;GROWTH;INF2;;10.0;21-Dec-2026",
            "148923;C;Direct Plan;GROWTH;INF3;;5.0;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual((result.added_count, result.replaced_count,
                          result.upgraded_count, result.updated_count),
                         (1, 1, 1, 2))

    def test_idempotent_second_merge_returns_none(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.99;21-Dec-2026",
            "122639;Test Late Fund Two;Direct Plan;Growth;INF001BBB003;;20.20;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertIsNotNone(result)
        # merging the same incoming into the merged output changes nothing
        merged_doc = parse_amfi_bytes(result.updated_text.encode())
        self.assertIsNone(merge_amfi_documents(merged_doc, incoming))
        # and after an upgrade-only merge too
        existing2 = parse_amfi_bytes(plan_payload([
            "148922;B;Direct Plan;GROWTH;INF2;;N.A.;21-Dec-2026",
        ]))
        incoming2 = parse_amfi_bytes(plan_payload([
            "148922;B;Direct Plan;GROWTH;INF2;;10.0;21-Dec-2026",
        ]))
        result2 = merge_amfi_documents(existing2, incoming2)
        self.assertEqual(result2.upgraded_count, 1)
        merged2 = parse_amfi_bytes(result2.updated_text.encode())
        self.assertIsNone(merge_amfi_documents(merged2, incoming2))

    def test_display_composition_never_appears_in_output(self):
        existing = self.make_existing()
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.99;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertNotIn(" - Direct Plan - Growth Option", result.updated_text)
        self.assertIn("Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH",
                      result.updated_text)


class TestCompatibleAppendFormat(unittest.TestCase):
    def test_run_block_structure_with_headings(self):
        existing = parse_amfi_bytes(plan_payload([
            "148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026",
            "122640;New Two;Direct Plan;Growth;INF8;;21.21;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        expected_append = (
            "\n" + CAT + "\n\n" + AMC + "\n"
            + "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026\n"
            + "122640;New Two;Direct Plan;Growth;INF8;;21.21;21-Dec-2026\n"
        )
        self.assertEqual(result.updated_text, existing.source_text + expected_append)

    def test_prefix_without_trailing_newline_gets_one(self):
        source = plan_payload(["148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026"]).decode()
        source = source.rstrip("\n")  # no terminator on final line
        existing = parse_amfi_bytes(source.encode())
        incoming = parse_amfi_bytes(plan_payload([
            "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertTrue(result.updated_text.startswith(source + "\n"))

    def test_crlf_prefix_and_block_newline(self):
        source = PLAN_HDR + "\r\n\r\n" + CAT + "\r\n\r\n\r\n" + AMC + "\r\n" \
            + "148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026\r\n"
        existing = parse_amfi_bytes(source.encode())
        incoming = parse_amfi_bytes(plan_payload([
            "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        expected_append = (
            "\r\n" + CAT + "\r\n\r\n" + AMC + "\r\n"
            + "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026\r\n"
        )
        self.assertEqual(result.updated_text, source + expected_append)

    def test_scheme_name_vs_nav_name_headers_are_compatible(self):
        existing = parse_amfi_bytes(plan_payload([
            "148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026",
        ], header=NAV_HDR))
        result = merge_amfi_documents(existing, incoming)
        # existing header (Scheme Name) is preserved; addition passes through raw
        self.assertTrue(result.updated_text.startswith(PLAN_HDR))
        self.assertIn("122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026",
                      result.updated_text)

    def test_runs_split_on_different_amc(self):
        existing = parse_amfi_bytes(plan_payload([
            "148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026",
        ]))
        incoming_text = (
            PLAN_HDR + "\n\n" + CAT + "\n\n\n" + AMC + "\n"
            "122639;New One;Direct Plan;Growth;INF9;;20.20;21-Dec-2026\n"
            "\nAnother Mutual Fund\n"
            "122640;New Two;Direct Plan;Growth;INF8;;21.21;21-Dec-2026\n"
        )
        incoming = parse_amfi_bytes(incoming_text.encode())
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.added_count, 2)
        self.assertIn("\n\n" + CAT + "\n\n" + AMC + "\n122639;", result.updated_text)
        self.assertIn("\n\nAnother Mutual Fund\n122640;", result.updated_text)


class TestIncompatibleRewrite(unittest.TestCase):
    def test_legacy_to_plan_retained_row_conversion_exact(self):
        # Original legacy 148921 row converted verbatim under the Plan header.
        existing = parse_amfi_bytes(leg_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026",
            "148918;Aditya Birla Sun Life Multi-Cap Fund-Regular Growth;INF209KB1Y23;;21.49;;;18-Aug-2026",
            "149383;Axis Multicap Fund - Direct Growth;INF846K013E0;;20.97;;;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "149383;Axis Multicap Fund;Direct Plan;Growth;INF846K013E0;;21.00;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        lines = result.updated_text.split("\n")
        self.assertEqual(lines[0], PLAN_HDR)
        # retained legacy rows keep raw names, blank Plan/Option, dropped
        # Repurchase/Sale, canonical date
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;;;INF209KB1Y49;;23.07;18-Aug-2026",
            lines)
        self.assertIn(
            "148918;Aditya Birla Sun Life Multi-Cap Fund-Regular Growth;;;INF209KB1Y23;;21.49;18-Aug-2026",
            lines)
        # changed key: synthesized winner field-serialized under target layout
        self.assertIn(
            "149383;Axis Multicap Fund;Direct Plan;Growth;INF846K013E0;;21.00;18-Aug-2026",
            lines)
        # LF endings, exactly one terminal newline, no trailing blank lines
        self.assertNotIn("\r", result.updated_text)
        self.assertTrue(result.updated_text.endswith("18-Aug-2026\n"))
        self.assertFalse(result.updated_text.endswith("\n\n"))

    def test_legacy_to_plan_duplicate_changed_key_suppressed_after_winner(self):
        existing = parse_amfi_bytes(leg_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026",
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;INF209KB1Y49;;23.08;;;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.10;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        self.assertEqual(result.updated_text.count("148921;"), 1)
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.10;18-Aug-2026",
            result.updated_text.split("\n"))

    def test_plan_to_legacy_incoming_keeps_existing_plan_layout(self):
        # existing is Plan/Option, incoming legacy: target stays the existing
        # Plan layout; winner falls back to the existing plan/option values.
        existing = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.07;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        incoming = parse_amfi_bytes(leg_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;INF209KB1Y49;;23.10;;;18-Aug-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        lines = result.updated_text.split("\n")
        self.assertEqual(lines[0], PLAN_HDR)
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;Direct Plan;GROWTH;INF209KB1Y49;;23.10;18-Aug-2026",
            lines)

    def test_plan_target_blank_plan_derived_from_legacy_name(self):
        # Winner with blank plan/option (both sides blank) derives the
        # canonical fallback from the legacy side's raw name.
        existing = parse_amfi_bytes(plan_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund;;;INF209KB1Y49;;23.07;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        incoming = parse_amfi_bytes(leg_payload([
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;INF209KB1Y49;;23.10;;;18-Aug-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        self.assertIn(
            "148921;Aditya Birla Sun Life Multi-Cap Fund-Direct Growth;Direct Plan;Growth Option;INF209KB1Y49;;23.10;18-Aug-2026",
            result.updated_text.split("\n"))

    def test_legacy_additions_appended_with_headings_in_rewrite(self):
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "122639;Brand New Fund;Direct Plan;Growth;INF001BBB003;;20.20;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.added_count, 1)
        lines = result.updated_text.split("\n")
        # converted existing row, then incoming heading + addition
        self.assertIn("148921;Old Fund-Direct Growth;;;INF209KB1Y49;;23.07;18-Aug-2026", lines)
        self.assertIn(CAT, lines)
        self.assertIn("122639;Brand New Fund;Direct Plan;Growth;INF001BBB003;;20.20;18-Aug-2026", lines)
        # addition comes after the existing content
        self.assertGreater(lines.index("122639;Brand New Fund;Direct Plan;Growth;INF001BBB003;;20.20;18-Aug-2026"),
                           lines.index("148921;Old Fund-Direct Growth;;;INF209KB1Y49;;23.07;18-Aug-2026"))

    def test_legacy_no_repurchase_target_drops_pair(self):
        # existing 6-col legacy is authoritative: incoming 8-col rows lose
        # Repurchase/Sale.
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;18-Aug-2026",
        ], header=LEG6_HDR))
        incoming = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.10;23.10;23.10;18-Aug-2026",
            "122639;Brand New Fund;INF001BBB003;;20.20;20.20;20.20;18-Aug-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual((result.replaced_count, result.added_count), (1, 1))
        lines = result.updated_text.split("\n")
        self.assertEqual(lines[0], LEG6_HDR)
        self.assertIn("148921;Old Fund-Direct Growth;INF209KB1Y49;;23.10;18-Aug-2026", lines)
        self.assertIn("122639;Brand New Fund;INF001BBB003;;20.20;18-Aug-2026", lines)

    def test_legacy_with_repurchase_target_emits_empty_pair(self):
        # existing 8-col legacy authoritative: incoming 6-col rows gain empty
        # Repurchase/Sale fields.
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.10;18-Aug-2026",
            "122639;Brand New Fund;INF001BBB003;;20.20;18-Aug-2026",
        ], header=LEG6_HDR))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual((result.replaced_count, result.added_count), (1, 1))
        lines = result.updated_text.split("\n")
        self.assertEqual(lines[0], LEG_HDR)
        self.assertIn("148921;Old Fund-Direct Growth;INF209KB1Y49;;23.10;;;18-Aug-2026", lines)
        self.assertIn("122639;Brand New Fund;INF001BBB003;;20.20;;;18-Aug-2026", lines)

    def test_legacy_with_repurchase_pair_keeps_incoming_values(self):
        # both sides have the pair: incoming raw Repurchase/Sale values win
        # for the changed key.
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;23.07;23.07;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.10;23.10;23.11;18-Aug-2026",
        ]))
        result = merge_amfi_documents(existing, incoming)
        self.assertEqual(result.replaced_count, 1)
        self.assertIn(
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.10;23.10;23.11;18-Aug-2026",
            result.updated_text.split("\n"))

    def test_rewrite_removes_trailing_blank_lines(self):
        source = (LEG_HDR + "\n\n" + CAT + "\n\n\n" + AMC + "\n"
                  "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026\n\n\n")
        existing = parse_amfi_bytes(source.encode())
        incoming = parse_amfi_bytes(plan_payload([
            "148921;New Fund;Direct Plan;Growth;INF209KB1Y49;;23.10;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        result = merge_amfi_documents(existing, incoming)
        self.assertTrue(result.updated_text.endswith("18-Aug-2026\n"))
        self.assertFalse(result.updated_text.endswith("\n\n"))
        self.assertNotIn("\r", result.updated_text)

    def test_incompatible_heading_drift_idempotent_regression(self):
        # Regression: a Plan snapshot merged into a stored legacy file rewrites
        # once; the second identical merge must return None.  The rewritten
        # file keeps the *existing* heading lines, so the winner's incoming
        # category/AMC text differs from the stored heading context — that
        # drift must not be seen as a change (category/AMC are excluded from
        # semantic record equality).
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026",
        ]))
        drifted_incoming = plan_payload([
            "148921;Old Fund;Direct Plan;Growth;INF209KB1Y49;;23.10;18-Aug-2026",
        ], date_token="18-Aug-2026").replace(
            CAT.encode(), b"Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )"
        ).replace(AMC.encode(), b"Other Mutual Fund")
        incoming = parse_amfi_bytes(drifted_incoming)

        result = merge_amfi_documents(existing, incoming)
        self.assertIsNotNone(result)
        self.assertEqual(result.replaced_count, 1)

        merged = parse_amfi_bytes(result.updated_text.encode())
        self.assertIsNone(merge_amfi_documents(merged, incoming))
        self.assertIsNone(merge_amfi_documents(merged, merged))
        # third time's the same: still no change, bytes stable
        self.assertIsNone(merge_amfi_documents(merged, incoming))

    def test_rewrite_idempotent_second_merge_none(self):
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;;;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "148921;New Fund;Direct Plan;Growth;INF209KB1Y49;;23.10;18-Aug-2026",
        ], date_token="18-Aug-2026"))
        result = merge_amfi_documents(existing, incoming)
        merged = parse_amfi_bytes(result.updated_text.encode())
        self.assertIsNone(merge_amfi_documents(merged, incoming))

    def test_no_changes_returns_none_even_when_incompatible(self):
        # existing 8-col legacy vs incoming 6-col legacy with identical
        # semantic content: no changes -> None despite incompatible layouts.
        existing = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;23.07;23.07;18-Aug-2026",
        ]))
        incoming = parse_amfi_bytes(leg_payload([
            "148921;Old Fund-Direct Growth;INF209KB1Y49;;23.07;18-Aug-2026",
        ], header=LEG6_HDR))
        self.assertIsNone(merge_amfi_documents(existing, incoming))


class TestMergeRejectsBadFields(unittest.TestCase):
    def test_serialized_field_with_separator_rejected(self):
        # a replacement winner whose name contains ';' cannot be serialized
        existing = parse_amfi_bytes(plan_payload([
            "148921;A;Direct Plan;GROWTH;INF1;;23.42;21-Dec-2026",
            "148922;B;Direct Plan;GROWTH;INF2;;9.0;21-Dec-2026",
        ]))
        incoming = parse_amfi_bytes(plan_payload([
            "148922;B;Direct Plan;GROWTH;INF2;;10.0;21-Dec-2026",
        ]))
        # forge a winner with an illegal name by mutating the incoming record
        from dataclasses import replace
        bad = replace(incoming.records[0], scheme_name="Bad;Name")
        from amfi.amfi_csv import AmfiDocument
        bad_doc = AmfiDocument(
            source_text=incoming.source_text, layout=incoming.layout,
            entries=incoming.entries, records=(bad,), invalid_nav_count=0)
        with self.assertRaises((AmfiFormatError, ValueError)):
            merge_amfi_documents(existing, bad_doc)


if __name__ == "__main__":
    unittest.main()
