# Build All and live Build Queue

- The library has separate Build All and Build Queue controls. Build All checks the full library instead of the current filter, searches only already-imported or discoverable inputs, and shows what will be queued before starting.
- The existing single-build worker, source validation, charging/schedule preferences, and title locks still apply. Already-built or pending games are not added, and updates and patches remain explicit per-title actions. No new source paths or licenses are persisted by the queue.
- The live dialog shows the current title, stage and progress separately from queued titles and recent outcomes. Existing queue controls can prioritize, move or remove waiting jobs, or pause/cancel the active build. Closing the dialog does not stop the queue. After process death, recovery continues to show only bounded hints and does not replay the original inputs.

**Verification:** Recovery and scheduling host tests passed, including batch retention of the active recovery hint. On the RP6 (Android 13), an isolated QA library with three intentionally invalid test inputs and one already-built fixture previewed only the three unbuilt titles. The dialog opened automatically and showed one in progress plus two queued. The jobs advanced serially after expected failures and all three outcomes appeared. No real games were queued.
