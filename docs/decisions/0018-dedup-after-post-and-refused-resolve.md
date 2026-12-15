# 0018. An alert is remembered as seen only after it was shown

**Date:** 15 December 2026
**Status:** implemented and tested on the laptop. Not run on a phone.
**Related:** 0014 (message ids and the responder's duplicate filter), the failure mode audit
of 15 December 2026, section 1

## Problem

Decision 0014 made the responder drop copies of an alert it had already seen. It saved the
id before posting the notification. A crash or a failed post between the two meant every later
copy was dropped and the responder never saw the alert at all.

## Decision

`AlertDeduplicator` saves an id only after its notification was posted. While an id is being
posted it is held in memory, so a second copy arriving on another thread at the same moment
is dropped. The receipts are unchanged: the delivered receipt is still queued before posting.
The only remaining error is the safe one, a copy shown twice after a crash that happens after
posting.

The same audit found that a resolve queued on the protected phone waited forever if its
report had been refused, which kept the upload worker retrying indefinitely. Such a resolve is
now marked refused as well.

## Alternatives

Keeping the old order and adding a "posted" flag to the saved list would need the same two
steps and the same crash window. Dropping the filter entirely would bring back the double
alerts 0014 removed.

## Tests

`AlertDeduplicatorTest` (5) and `aResolveWhoseReportWasRefusedStopsWaitingInsteadOfRetryingForever`.
