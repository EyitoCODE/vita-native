# Library view selection extraction

The library activity delegates one responsibility: selecting visible rows from the scanned catalog and still-pending titles. The new helper keeps exact title IDs, source precedence and row order, applies the existing region/build/ownership filters, and preserves region labels when related editions are filtered out. The activity still owns scanning, the current title, focus, navigation, dialogs and launch handling. An initial loading view no longer evaluates display filters before results are ready.

This is a bounded refactor, not a new collection or a rewrite. It makes no changes to storage or saved settings, and reads no external files. Desktop fixtures verify ordered exact-ID deduplication, queued-only visibility, preservation of scanned metadata, lazy ownership checks, and unchanged edition labels. Android focus and navigation still belong in the parked candidate pass.
