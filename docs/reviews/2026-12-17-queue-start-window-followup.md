# Build queue start-window follow-up

The scheduler's existing start rules are unchanged. A blocked queue now explains if charger power, the selected local time window, or both are needed. The queue view shows the reason on the first waiting item when nothing is active. The settings summary and the existing build status and notification also use the combined reason. The rendered window uses the same device time format as the Settings picker. It shows configured hours, not a guaranteed start time.

Host fixtures cover enabled/disabled restrictions, combined blockers, inclusive start and exclusive end, crossing midnight, and equal start/end meaning all day. No extra alarms or background wakeups were added. This does not alter cancellation, active jobs, wake locks, existing polling, Android foreground-service behavior, or queue recovery. Real Android battery-change and overnight-start checks remain pending.
