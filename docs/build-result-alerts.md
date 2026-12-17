# Background build result alerts

In **Settings > Library > Builds > Build result alerts**, you can opt in to a separate notification when a new game or patch build finishes or fails while Vita Native is in the background. The setting is off by default. On Android 13 and later, enabling it can also open Android's notification permission prompt. If Android blocks the alerts, tap the row again to open Android notification settings or turn them off.

This setting does not change the required foreground-service progress notification, build scheduling, cancellation, or saving. Reusing a ready build, canceling one, or an interruption does not produce a completion alert. Tapping opens the library without launching a game. Alerts show the title ID, not a file path or raw build log.

## Device check

Use a disposable, separately packaged Android 13+ QA build and test inputs.

1. Verify there is no permission prompt on a fresh launch or upgrade. Leave the setting off and finish a new build in the background. No result alert should appear.
2. Turn it on and deny the Android prompt. Confirm **Blocked** and complete a new test build. The in-app result should still work.
3. Allow notifications in Android settings. While another app is in front, finish one new build and run a separately induced benign failure. Verify their distinct alerts and that tapping opens Vita Native.
4. Reuse a ready build and cancel another. Neither should create an alert. While Vita Native is in front, confirm its normal in-app result is visible without a separate alert.
5. Turn the feature off while a result alert is visible. It should clear only result alerts, not build progress.
