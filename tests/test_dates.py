"""Tests for the shared IST publication-date helper (issue #29/#39 seam)."""

import unittest
from datetime import date, datetime, timezone, timedelta

from amfi.dates import IST, default_publication_date


class TestDefaultPublicationDate(unittest.TestCase):
    def test_ist_offset_is_fixed(self):
        self.assertEqual(IST.utcoffset(None), timedelta(hours=5, minutes=30))

    def test_boundary_just_before_ist_midnight_is_day_before(self):
        # 2026-12-22 18:29:59 UTC == 2026-12-22 23:59:59 IST -> yesterday = 2026-12-21
        now = datetime(2026, 12, 22, 18, 29, 59, tzinfo=timezone.utc)
        self.assertEqual(default_publication_date(now), date(2026, 12, 21))

    def test_boundary_at_ist_midnight_rolls_to_same_utc_day(self):
        # 18:30:00 UTC == 2026-12-23 00:00:00 IST -> yesterday = 2026-12-22
        now = datetime(2026, 12, 22, 18, 30, 0, tzinfo=timezone.utc)
        self.assertEqual(default_publication_date(now), date(2026, 12, 22))

    def test_later_utc_evening_same_ist_day(self):
        now = datetime(2026, 12, 22, 19, 0, 0, tzinfo=timezone.utc)
        self.assertEqual(default_publication_date(now), date(2026, 12, 22))

    def test_naive_datetime_treated_as_utc(self):
        self.assertEqual(
            default_publication_date(datetime(2026, 12, 22, 18, 29, 59)),
            date(2026, 12, 21),
        )
        self.assertEqual(
            default_publication_date(datetime(2026, 12, 22, 18, 30, 0)),
            date(2026, 12, 22),
        )

    def test_aware_non_utc_timezone_converted_to_utc(self):
        # 2026-12-23 00:29:59 IST (as an aware IST datetime) == 2026-12-22 18:59:59 UTC;
        # IST date is 12-23, so yesterday IST is 12-22.
        now = datetime(2026, 12, 23, 0, 29, 59, tzinfo=IST)
        self.assertEqual(default_publication_date(now), date(2026, 12, 22))

    def test_injectable_now_is_optional(self):
        # Without injection the result is simply yesterday-IST relative to the
        # current clock; assert it is a date in a sane recent range.
        got = default_publication_date()
        self.assertIsInstance(got, date)
        today_utc = datetime.now(timezone.utc).astimezone(IST).date()
        self.assertLessEqual(got, today_utc)
        self.assertGreaterEqual(got, date.fromordinal(today_utc.toordinal() - 2))


if __name__ == "__main__":
    unittest.main()
