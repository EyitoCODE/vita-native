# Report a problem without sharing private files

Check [Troubleshooting](troubleshooting.md) first. For a repeatable bug, use **Report compatibility** where available or search [GitHub Issues](https://github.com/EyitoCODE/vita-native/issues) before [opening the bug-report form](https://github.com/EyitoCODE/vita-native/issues/new?template=bug_report.yml). For setup questions, the [official community Discord](https://discord.gg/zcxVEgkZR) has a **#build-help** forum.

## What to include

Copy the following into your report and fill in what you know. **Not tested** is better than a guess.

~~~text
Vita Native version and where you got the APK:
Device model, Android version, and chipset/GPU if known:
Release or test build:
Where it stopped: install / firmware / input check / queue / compile / link / launch
Exact message and last visible stage:
Steps I took (short list):
Input type: extracted folder / game ZIP / linked emulator folder
Game region, title ID, and version (only for build or launch compatibility):
Game-data location: internal / SD / USB
Graphics driver and settings changed from default, if relevant:
What I already tried, and what happened:
~~~

If the build passed but the game crashed, say so explicitly. If the queue is waiting, say whether charging or a start window is enabled. A useful report separates what happened from what you think caused it.

## What not to include

Don't attach game files, executable dumps, firmware, save files, licenses, keys, full storage listings, or raw frame captures. Crop screenshots to the relevant error and remove personal paths, file names, and account identifiers. If **Export build log** is available, review the export and share a short relevant excerpt with those details removed. Don't reproduce a risky failure again just to make a new log if you already have the evidence.
