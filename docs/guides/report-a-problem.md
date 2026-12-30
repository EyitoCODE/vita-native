# Report a problem without sharing private files

Start with the [v0.12.0 troubleshooting guide](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/troubleshooting.md) for the public APK or [candidate troubleshooting](troubleshooting.md) for the unreleased v0.15.29 build.

For a repeatable bug, use **Report compatibility** where available or search [GitHub Issues](https://github.com/EyitoCODE/vita-native/issues) before [opening the bug-report form](https://github.com/EyitoCODE/vita-native/issues/new?template=bug_report.yml). For setup questions, the [official community Discord](https://discord.gg/zcxVEgkZR) has a **#build-help** forum.

## What to include

Copy the relevant lines into your report. Mark anything you haven't checked as **Not tested**.

~~~text
Vita Native version, build number and APK source
Device model, Android version and chipset or GPU
Fresh install or update, including previous version if known
First failed stage (install, firmware, review, queue, compile, link, launch, play or restore)
Exact message and last visible progress
Steps to reproduce, expected result and actual result
Game region, title ID and revision
Input type (folder, ZIP, linked emulator folder or local PKG)
Game storage (internal, SD or USB)
Compiler worker count selected and actual count if shown
Graphics driver and settings changed from default
What I already tried and what happened
~~~

If a game crashed after a successful build, mention the last screen you saw. For an upgrade, mention any older-build warning and whether you tried the retained build or a reviewed rebuild. For a waiting queue, include any charging or start-time conditions.

## What not to include

Keep games, executable dumps, firmware, saves, licenses, keys, full storage listings and raw frame captures private. Crop screenshots to the relevant error and remove personal paths, file names and account identifiers. If **Export build log** is available, review the export and share only a short redacted excerpt. Avoid repeating a risky failure just to collect a new log.
