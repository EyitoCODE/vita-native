# December 17 review follow-up: patch CI coverage

This addresses the workflow portion of [baseline finding 12](2026-12-16/vita-015-review.md). The patch catalog workflow previously depended on a list of changed paths for pull requests and only ran on pushes to the development branch. Java-only, generated runtime, and integration-branch changes could miss at least one check.

Both workflows now use the same branch list for pull requests and pushes: `main`, `develop/v0.15.0`, and `develop/v0.15.0-pr-integration`. They intentionally have no file-path filters. Pull request edits, including a change of base branch, and marking a draft ready for review are explicit triggers, in addition to open, reopen, and synchronize. The cost is that documentation-only changes also receive these checks.

- **Check community patches** lints the catalog and compares the generated Android asset. It uses the same pinned checkout revision as the source workflow.
- **Check Vita Native source** still owns all synthetic patch fixtures along with the rest of the PC source suites. Patch fixtures are no longer duplicated in the lightweight workflow.
- Both workflows use read-only repository permissions with checkout credential persistence disabled. No branch-protection settings, release steps, signing, device tests, or artifact publication were added.

See [GitHub's workflow syntax](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax) and [pull request activity types](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request). Local checks cover the workflow definitions and the scripts they invoke. A live GitHub Actions run remains unverified until the workflows are pushed.
