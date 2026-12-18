# Community report dates and coverage

The browser shows visible matches versus valid saved entries, and labels the time of the last successful local fetch. A refresh error keeps the old list, counts and fetch time. Each row shows the UTC calendar date the GitHub issue was opened, or an unavailable date for a legacy row. This uses the existing [list-repository-issues response](https://docs.github.com/en/rest/issues/issues#list-repository-issues) and does not create another request. Stored labels and badge parsing are unchanged.

The count applies to the downloaded issue index, not every GitHub issue or a unique-device tally. The issue's opening date is not a compatibility test date, and a fresh download does not imply recent testing. No timing data, raw logs, device identifiers or search terms were added to the request. No reports are verified merely by appearing here.

PC fixtures cover UTC formatting, missing and malformed dates, and mismatched shown/saved counts. Live GitHub refresh and Android rendering remain untested.
