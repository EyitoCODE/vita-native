# Compiler cache miss counts

The on-device compiler records three aggregate reasons when the object cache is available: no matching record, failed format/length/digest validation, or a record that could not be read. The copyable timing report accepts only the expected numeric event and verifies that the counts sum to the number compiled for the primary stock/update compiler invocation. It does not show paths, object names, or cache keys. Older compilers or early failures may lack this evidence; an unavailable or disabled cache is still reported separately.

A missing record does not tell the user whether the cache was cold, an entry was evicted, or inputs changed. The change adds no reads, changes no cache key, and leaves staging errors as build errors rather than counting them as misses. No memory measurements are implied.

PC fixtures cover missing and warm records, invalid/truncated data, denied cache reads, and rejection of malformed or inconsistent report fields. Real Android timing and share-sheet behavior remain untested.
