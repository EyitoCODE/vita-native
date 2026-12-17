# Frontend shortcut preview and handoff

The existing frontend copy/export menu has a preview with title, region, catalog revision if known, and local build or storage status. A hosted game uses the profile active at launch; current profile information is preview only, with no profile, save, game path or patch selection in the marker file. Export names and contents remain compatible with the prior version.

External launch parsing uses the same title ID rules across direct IDs and marker names. A supported pending request can wait during first discovery. If that scan fails and no installed game can be opened, the app consumes the request and explains how to retry. Existing installed titles can still route without discovery. No changes to Android exported components, shortcut compatibility claims, active profile rules, or game files.

Host fixtures cover link/name/byte formatting, accepted legacy marker names, invalid IDs, and first-scan routing outcomes. Actual Android Intent delivery, live storage disconnect, and the third-party frontend apps remain unverified in this pass.
