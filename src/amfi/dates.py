"""Shared date helpers for the AMFI pipeline.

The publication cutoff is defined in Indian Standard Time (IST): AMFI
publishes a day's NAV list during the IST evening, so "yesterday IST" is the
latest date we can reasonably expect to be published.  IST is expressed as a
fixed UTC offset (``+05:30``) so that the pipeline does not depend on the
``zoneinfo`` / ``tzdata`` packages being available in the production image.
"""

from datetime import date, datetime, timedelta, timezone

IST = timezone(timedelta(hours=5, minutes=30), name="IST")


def default_publication_date(now: datetime | None = None) -> date:
    """Return *yesterday* in IST for the given instant (default: now).

    ``now`` may be naive (treated as UTC) or aware in any timezone; it is
    converted to UTC first so the result is independent of the host's local
    timezone.  The helper takes the instant as an argument precisely so tests
    can pin the clock; both the fetch default end date and the publication
    canary default target derive from this single seam.
    """
    if now is None:
        now = datetime.now(timezone.utc)
    if now.tzinfo is None:
        now = now.replace(tzinfo=timezone.utc)
    ist_now = now.astimezone(IST)
    return ist_now.date() - timedelta(days=1)
