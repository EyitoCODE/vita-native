# Record game compatibility evidence

The [public compatibility table](../compatibility/README.md) is generated from [evidence records](../compatibility/evidence.json). It does not control the app's library, build eligibility, patch catalog, or compatibility labels in the APK.

When reporting an upgrade, include both app builds and whether you launched the previous game build or rebuilt it. For a compiler issue, include the selected worker count and the last stage you saw. Keep device results separate from package checks. A result for US Gravity Rush (PCSA00011) applies only to that edition.

1. Add a record for a concrete observation. Include the game, exact title ID, revision if known, app/build, environment, stage, level, source link and a short note. Use **Not reported** instead of guessing. Distinguish submitted, host-verified, and device-tested evidence; a synthetic fixture is not gameplay.
2. Cite a GitHub report or a checked-in review. State the limits clearly: a launch is not a playthrough, a linker failure is not a launch failure, and a QA APK doesn't establish production compatibility. Do not include any proprietary files, personal information or private build logs.
3. Run `python tools/repo_checks.py render-compatibility` and commit the updated table. Then run `python tools/repo_checks.py check`. CI checks local docs links and the generated table without changing or publishing anything.

A player can also use the ordinary [bug-report form](https://github.com/EyitoCODE/vita-native/issues/new?template=bug_report.yml). No CLI or pull request is required to report a game issue.
