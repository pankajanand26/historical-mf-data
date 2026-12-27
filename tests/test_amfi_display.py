"""Tests for the display-name composer and Android classifier parity (issue #34).

All "real data" examples below are rows observed in the actual AMFI CSVs
(data/2026/08/19.csv, 08/20.csv, 12/21.csv).
"""

import unittest

from amfi.amfi_csv import classify_display_name, compose_scheme_display_name


def compose_twice(name, plan="", option=""):
    warnings1 = []
    out1 = compose_scheme_display_name(name, plan, option, warnings=warnings1)
    warnings2 = []
    out2 = compose_scheme_display_name(out1, plan, option, warnings=warnings2)
    return out1, out2, warnings1, warnings2


class TestClassifyDisplayName(unittest.TestCase):
    """Must exactly mirror Android AmfiCsvParser.classifyPlan/Option("", name)."""

    def test_plan_classification_order(self):
        self.assertEqual(classify_display_name("Foo Fund - Direct Plan")[0], "Direct")
        self.assertEqual(classify_display_name("Foo Fund - Regular Plan")[0], "Regular")
        # 'direct' wins over 'regular' when both present (Kotlin order)
        self.assertEqual(
            classify_display_name("Regular Savings Fund - Direct Plan")[0], "Direct")
        self.assertEqual(classify_display_name("BANK OF INDIA FUND")[0], "Other")

    def test_option_trailing_beats_generic_tokens(self):
        # Trailing option segment wins over generic name tokens: a Dividend
        # Yield fund's growth plan must not classify as IDCW.
        self.assertEqual(
            classify_display_name("ICICI Prudential Dividend Yield Equity Fund Growth Option")[1],
            "Growth")
        self.assertEqual(
            classify_display_name("Baroda BNP Paribas Dividend Yield Fund - Regular Plan - Growth Option")[1],
            "Growth")

    def test_option_bonus_beats_growth_in_name(self):
        self.assertEqual(
            classify_display_name("Nippon India Growth Mid Cap Fund-Growth Plan-Bonus Option")[1],
            "Bonus")

    def test_option_generic_token_fallback(self):
        self.assertEqual(classify_display_name("Sundaram Growth Fund")[1], "Growth")
        self.assertEqual(classify_display_name("Sundaram Bonus Fund")[1], "Bonus")
        self.assertEqual(classify_display_name("Sundaram Dividend Fund")[1], "IDCW")
        self.assertEqual(
            classify_display_name("Sundaram Income Distribution Fund")[1], "IDCW")

    def test_option_income_distribution_cum_capital_withdrawal(self):
        self.assertEqual(
            classify_display_name(
                "Sundaram Multi Cap Fund - Income Distribution CUM Capital Withdrawal")[1],
            "IDCW")

    def test_option_other(self):
        self.assertEqual(classify_display_name("HSBC Liquid Fund")[1], "Other")

    def test_option_trailing_without_option_word(self):
        self.assertEqual(classify_display_name("UTI-Dividend Yield Fund.-Growth")[1], "Growth")
        self.assertEqual(
            classify_display_name("Aditya Birla Sun Life Multi-Cap Fund-Direct IDCW")[1], "IDCW")


class TestComposeDisplayName(unittest.TestCase):
    def _check(self, name, plan, option, expected, expected_warnings=()):
        warnings = []
        out = compose_scheme_display_name(name, plan, option, warnings=warnings)
        self.assertEqual(out, expected, (name, plan, option))
        self.assertEqual([w for w in warnings if w != "display_name_parity_mismatch"],
                         list(expected_warnings), (name, plan, option))
        # exact target classification from the expected suffix text
        if expected.endswith(" - Direct Plan"):
            self.assertEqual(classify_display_name(out)[0], "Direct")
        if expected.endswith(" - Regular Plan"):
            self.assertEqual(classify_display_name(out)[0], "Regular")
        if expected.endswith(" - Growth Option"):
            self.assertEqual(classify_display_name(out)[1], "Growth")
        if expected.endswith(" - IDCW Option"):
            self.assertEqual(classify_display_name(out)[1], "IDCW")
        if expected.endswith(" - Bonus Option"):
            self.assertEqual(classify_display_name(out)[1], "Bonus")
        # idempotency
        out1, out2, w1, w2 = compose_twice(name, plan, option)
        self.assertEqual(out1, expected)
        self.assertEqual(out2, expected)
        self.assertNotIn("plan_name_conflict", w2)

    def test_blank_name_returns_empty(self):
        self.assertEqual(compose_scheme_display_name("   "), "")
        self.assertEqual(compose_scheme_display_name(""), "")

    # ---- mandatory exact examples: all 19 approved rows ----
    # The table below enumerates every row of the approved mandatory list
    # (16 real 2026 rows + legacy Nippon + legacy already-correct 148921 +
    # synthetic Direct Tax Savings).  Each row is also covered by an
    # individually-named test method in this section.

    MANDATORY_EXAMPLES = [
        # (label, scheme_name, plan, option, expected, expected_warnings,
        #  expected classification or None to skip)
        ("120550 08-19 Direct/Monthly IDCW",
         "Aditya Birla Sun Life Regular Savings Fund", "Direct Plan", "Monthly IDCW",
         "Aditya Birla Sun Life Regular Savings Fund - Direct Plan - IDCW Option",
         [], ("Direct", "IDCW")),
        ("120705 08-19 Direct/GROWTH",
         "Aditya Birla Sun Life Regular Savings Fund", "Direct Plan", "GROWTH",
         "Aditya Birla Sun Life Regular Savings Fund - Direct Plan - Growth Option",
         [], ("Direct", "Growth")),
        ("118994 08-19 Direct/Growth",
         "DSP Regular Savings Fund", "Direct Plan", "Growth",
         "DSP Regular Savings Fund - Direct Plan - Growth Option",
         [], ("Direct", "Growth")),
        ("129310 08-20 Regular/Growth",
         "ICICI Prudential Dividend Yield Equity Fund Growth Option", "Regular Plan", "Growth",
         "ICICI Prudential Dividend Yield Equity Fund - Regular Plan - Growth Option",
         [], ("Regular", "Growth")),
        ("103026 08-20 Regular/Growth",
         "UTI-Dividend Yield Fund.-Growth", "Regular Plan", "Growth",
         "UTI-Dividend Yield Fund. - Regular Plan - Growth Option",
         [], ("Regular", "Growth")),
        ("152810 08-20 Regular/Growth Option (plan conflict)",
         "Baroda BNP Paribas Dividend Yield Fund - Direct Plan - Growth Option",
         "Regular Plan", "Growth Option",
         "Baroda BNP Paribas Dividend Yield Fund - Regular Plan - Growth Option",
         ["plan_name_conflict"], ("Regular", "Growth")),
        ("120038 08-20 Regular/Direct (plan conflict)",
         "HSBC Liquid Fund -  Growth Direct", "Regular Plan", "Direct",
         "HSBC Liquid Fund - Regular Plan - Growth Option",
         ["plan_name_conflict"], ("Regular", "Growth")),
        ("120038 12-21 Regular/Direct (Other option)",
         "HSBC Liquid Fund", "Regular Plan", "Direct",
         "HSBC Liquid Fund - Regular Plan",
         [], ("Regular", "Other")),
        ("152810 12-21 Direct/Growth Option",
         "Baroda BNP Paribas Dividend Yield Fund", "Direct Plan", "Growth Option",
         "Baroda BNP Paribas Dividend Yield Fund - Direct Plan - Growth Option",
         [], ("Direct", "Growth")),
        ("148921 12-21 Direct/GROWTH",
         "Aditya Birla Sun Life Multi-Cap Fund", "Direct Plan", "GROWTH",
         "Aditya Birla Sun Life Multi-Cap Fund - Direct Plan - Growth Option",
         [], ("Direct", "Growth")),
        ("148919 12-21 Regular/IDCW Payout",
         "Aditya Birla Sun Life Multi-Cap Fund", "Regular Plan", "IDCW Payout",
         "Aditya Birla Sun Life Multi-Cap Fund - Regular Plan - IDCW Option",
         [], ("Regular", "IDCW")),
        ("100376 08-19 Regular/Growth Option",
         "Nippon India Growth Mid Cap Fund", "Regular Plan", "Growth Option",
         "Nippon India Growth Mid Cap Fund - Regular Plan - Growth Option",
         [], ("Regular", "Growth")),
        ("100376 12-21 Regular/Bonus Option",
         "Nippon India Growth Mid Cap Fund", "Regular Plan", "Bonus Option",
         "Nippon India Growth Mid Cap Fund - Regular Plan - Bonus Option",
         [], ("Regular", "Bonus")),
        ("152807 12-21 Regular/Growth Option",
         "Baroda BNP Paribas Dividend Yield Fund", "Regular Plan", "Growth Option",
         "Baroda BNP Paribas Dividend Yield Fund - Regular Plan - Growth Option",
         [], ("Regular", "Growth")),
        ("149668 12-21 Direct/IDCW",
         "Sundaram Multi Cap Fund (Formerly Known as Principal Multi Cap Growth Fund)",
         "Direct Plan", "IDCW",
         "Sundaram Multi Cap Fund (Formerly Known as Principal Multi Cap "
         "Growth Fund) - Direct Plan - IDCW Option",
         [], ("Direct", "IDCW")),
        ("110601 12-21 blank plan/Bonus",
         "BANK OF INDIA LARGE & MID CAP FUND", "", "Bonus",
         "BANK OF INDIA LARGE & MID CAP FUND - Bonus Option",
         [], ("Other", "Bonus")),
        ("legacy 100376 Growth Plan-Bonus Option + Regular/Bonus",
         "Nippon India Growth Mid Cap Fund-Growth Plan-Bonus Option",
         "Regular Plan", "Bonus Option",
         "Nippon India Growth Mid Cap Fund-Growth Plan - Regular Plan - Bonus Option",
         [], ("Regular", "Bonus")),
        ("legacy 148921 already-correct Direct Growth unchanged",
         "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth", "Direct Plan", "Growth",
         "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth",
         [], ("Direct", "Growth")),
        ("synthetic Direct Tax Savings + Regular/Growth (unresolvable)",
         "Direct Tax Savings Fund - Growth Option", "Regular Plan", "Growth",
         "Direct Tax Savings Fund - Growth Option",
         ["unresolvable_plan_conflict"], None),
    ]

    def test_mandatory_examples_table_covers_all_19(self):
        rows = self.MANDATORY_EXAMPLES
        self.assertEqual(len(rows), 19)
        labels = [row[0] for row in rows]
        self.assertEqual(len(set(labels)), 19)  # every row uniquely labelled
        for label, name, plan, option, expected, expected_warnings, target in rows:
            with self.subTest(label=label):
                warnings = []
                out = compose_scheme_display_name(name, plan, option,
                                                  warnings=warnings)
                self.assertEqual(out, expected)
                self.assertEqual(
                    [w for w in warnings if w != "display_name_parity_mismatch"],
                    expected_warnings)
                if target is not None:
                    self.assertEqual(classify_display_name(out), target)
                # idempotency: same raw inputs, same string, no new conflict
                warnings2 = []
                out2 = compose_scheme_display_name(out, plan, option,
                                                   warnings=warnings2)
                self.assertEqual(out2, expected)
                self.assertNotIn("plan_name_conflict", warnings2)

    def test_120550_0819_direct_monthly_idcw(self):
        self._check(
            "Aditya Birla Sun Life Regular Savings Fund", "Direct Plan", "Monthly IDCW",
            "Aditya Birla Sun Life Regular Savings Fund - Direct Plan - IDCW Option")

    def test_120705_0819_direct_growth(self):
        self._check(
            "Aditya Birla Sun Life Regular Savings Fund", "Direct Plan", "GROWTH",
            "Aditya Birla Sun Life Regular Savings Fund - Direct Plan - Growth Option")

    def test_118994_0819_direct_growth(self):
        self._check(
            "DSP Regular Savings Fund", "Direct Plan", "Growth",
            "DSP Regular Savings Fund - Direct Plan - Growth Option")

    def test_129310_0820_regular_growth(self):
        self._check(
            "ICICI Prudential Dividend Yield Equity Fund Growth Option", "Regular Plan", "Growth",
            "ICICI Prudential Dividend Yield Equity Fund - Regular Plan - Growth Option")

    def test_103026_0820_regular_growth(self):
        self._check(
            "UTI-Dividend Yield Fund.-Growth", "Regular Plan", "Growth",
            "UTI-Dividend Yield Fund. - Regular Plan - Growth Option")

    def test_152810_0820_regular_growth_conflict(self):
        self._check(
            "Baroda BNP Paribas Dividend Yield Fund - Direct Plan - Growth Option",
            "Regular Plan", "Growth Option",
            "Baroda BNP Paribas Dividend Yield Fund - Regular Plan - Growth Option",
            expected_warnings=["plan_name_conflict"])

    def test_120038_0820_regular_direct_conflict(self):
        self._check(
            "HSBC Liquid Fund -  Growth Direct", "Regular Plan", "Direct",
            "HSBC Liquid Fund - Regular Plan - Growth Option",
            expected_warnings=["plan_name_conflict"])

    def test_120038_1221_regular_direct_other_option(self):
        self._check(
            "HSBC Liquid Fund", "Regular Plan", "Direct",
            "HSBC Liquid Fund - Regular Plan")
        out = compose_scheme_display_name("HSBC Liquid Fund", "Regular Plan", "Direct")
        self.assertEqual(classify_display_name(out), ("Regular", "Other"))

    def test_152810_1221_direct_growth(self):
        self._check(
            "Baroda BNP Paribas Dividend Yield Fund", "Direct Plan", "Growth Option",
            "Baroda BNP Paribas Dividend Yield Fund - Direct Plan - Growth Option")

    def test_148921_1221_direct_growth(self):
        self._check(
            "Aditya Birla Sun Life Multi-Cap Fund", "Direct Plan", "GROWTH",
            "Aditya Birla Sun Life Multi-Cap Fund - Direct Plan - Growth Option")

    def test_148919_1221_regular_idcw_payout(self):
        self._check(
            "Aditya Birla Sun Life Multi-Cap Fund", "Regular Plan", "IDCW Payout",
            "Aditya Birla Sun Life Multi-Cap Fund - Regular Plan - IDCW Option")

    def test_100376_0819_regular_growth(self):
        self._check(
            "Nippon India Growth Mid Cap Fund", "Regular Plan", "Growth Option",
            "Nippon India Growth Mid Cap Fund - Regular Plan - Growth Option")

    def test_100376_1221_regular_bonus(self):
        self._check(
            "Nippon India Growth Mid Cap Fund", "Regular Plan", "Bonus Option",
            "Nippon India Growth Mid Cap Fund - Regular Plan - Bonus Option")

    def test_152807_1221_regular_growth(self):
        self._check(
            "Baroda BNP Paribas Dividend Yield Fund", "Regular Plan", "Growth Option",
            "Baroda BNP Paribas Dividend Yield Fund - Regular Plan - Growth Option")

    def test_149668_1221_direct_idcw_long_name(self):
        self._check(
            "Sundaram Multi Cap Fund (Formerly Known as Principal Multi Cap Growth Fund)",
            "Direct Plan", "IDCW",
            "Sundaram Multi Cap Fund (Formerly Known as Principal Multi Cap Growth Fund)"
            " - Direct Plan - IDCW Option")

    def test_110601_1221_blank_plan_bonus(self):
        self._check(
            "BANK OF INDIA LARGE & MID CAP FUND", "", "Bonus",
            "BANK OF INDIA LARGE & MID CAP FUND - Bonus Option")
        out = compose_scheme_display_name("BANK OF INDIA LARGE & MID CAP FUND", "", "Bonus")
        self.assertEqual(classify_display_name(out), ("Other", "Bonus"))

    def test_100376_legacy_nippon_growth_plan_bonus_option(self):
        self._check(
            "Nippon India Growth Mid Cap Fund-Growth Plan-Bonus Option",
            "Regular Plan", "Bonus Option",
            "Nippon India Growth Mid Cap Fund-Growth Plan - Regular Plan - Bonus Option")

    def test_148921_legacy_already_correct_unchanged(self):
        # mandatory row 18: already-correct legacy name must stay untouched
        name = "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth"
        warnings = []
        out = compose_scheme_display_name(name, "Direct Plan", "Growth", warnings=warnings)
        self.assertEqual(out, name)
        self.assertEqual(warnings, [])
        self.assertEqual(classify_display_name(out), ("Direct", "Growth"))

    def test_synthetic_direct_tax_savings_unresolvable(self):
        # mandatory row 19: never deletes the internal 'Direct'
        name = "Direct Tax Savings Fund - Growth Option"
        warnings = []
        out = compose_scheme_display_name(name, "Regular Plan", "Growth", warnings=warnings)
        self.assertEqual(out, name)
        self.assertIn("unresolvable_plan_conflict", warnings)
        out2, _, _, _ = compose_twice(name, "Regular Plan", "Growth")
        self.assertEqual(out2, name)

    # ---- additional synthetic edge cases (beyond the mandatory 19) ----

    def test_non_suffix_regular_savings_with_direct(self):
        # 'Regular' is part of the fund name (not a trailing suffix) and must
        # be preserved; Direct wins the plan classification.
        self._check(
            "Aditya Birla Sun Life Regular Savings Fund", "Direct Plan", "Growth",
            "Aditya Birla Sun Life Regular Savings Fund - Direct Plan - Growth Option")

    def test_blank_plan_option_falls_back_to_name(self):
        # No explicit plan/option: target equals the name's own classification,
        # so the name is returned unchanged.
        name = "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth"
        out = compose_scheme_display_name(name, "", "")
        self.assertEqual(out, name)

    def test_peeled_option_normalized_when_target_matches(self):
        # Trailing '-Growth' is peeled and re-appended canonically.
        self._check(
            "Some Fund - Growth", "Direct Plan", "Growth",
            "Some Fund - Direct Plan - Growth Option")

    def test_option_only_change(self):
        self._check(
            "Some Fund", "", "IDCW",
            "Some Fund - IDCW Option")

    def test_plan_only_change(self):
        self._check(
            "Some Fund", "Regular Plan", "",
            "Some Fund - Regular Plan")

    def test_option_idcw_from_dividend_synonym(self):
        self._check(
            "Some Fund", "Direct Plan", "Dividend",
            "Some Fund - Direct Plan - IDCW Option")

    def test_warnings_list_optional(self):
        out = compose_scheme_display_name("Some Fund", "Direct Plan", "Growth")
        self.assertEqual(out, "Some Fund - Direct Plan - Growth Option")

    def test_case_insensitive_plan_recognition(self):
        self._check(
            "Some Fund", "direct plan", "growth",
            "Some Fund - Direct Plan - Growth Option")


if __name__ == "__main__":
    unittest.main()
