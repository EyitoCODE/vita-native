# Regional library filtering and edition labels

Region is a local view filter, combined with existing build and My Games filters. It uses the region already encoded by the Vita title ID, not a playability prediction. The filter survives recreation of the library screen; clearing filters resets region and build state, not My Games only. An explicit launcher shortcut clears the view filters before resolving its exact title. Related titles from the existing regional catalog keep separate tiles and show region and title ID even when the selected filter leaves only one visible. Build readiness no longer depends on the compatibility badge.

There are no new network calls, automatic region choices, deduplication of editions, renaming, file writes, or save/patch changes. The review does not add new supported games.

PC fixtures cover title classification, an unknown region, previous filter restoration, and keeping two exact IDs from the same region separate. Android focus, visual labels, actual provider storage and launch behavior still need the final device pass.
