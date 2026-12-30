# Hosted in-game pause (v0.14 draft)

> These development notes describe an earlier interface. For the v0.15.29 preview, see the [Quick menu guide](guides/playing-and-settings.md).

The in-game session menu has Pause game. The paused session presents a centered Resume game control; touch or controller Confirm/Start resumes without forwarding that key press to the game. Locking the screen or leaving the game requests the same hold through the Android activity lifecycle. Returning to a retained process does not silently resume. The pause uses the existing native guest clock, vblank, and audio gate, with a separate hold flag so closing the native quick menu cannot release it. An APK must be packaged with the rebuilt runtime implementing the JNI bridge; old native binaries retain their existing behavior. No changes to the build queue or Android OS power/thermal behavior.

Full power-off or Android process death ends the live session. This is not a save state or a substitute for in-game saves. Confirm on a disposable profile: open quick settings and close it, manually pause with touch and gamepad, verify no game time/audio advances, resume; repeat for Home/return and screen lock/unlock; try a background quick-settings state and confirm explicit Resume remains required. Verify pause and return do not inject a game input, playtime excludes the pause, Exit still works and the same in-game save reloads. Do not infer gameplay correctness from Java/UI packaging or from a prebuilt runtime.

## QA status

The separate, locally signed dev.vitanative.pauseqa APK builds with the native hold bridge present and passes signature and alignment checks. No compiled game module is bundled. This is a host packaging check only: on-device gameplay, controls, audio, timekeeping, and lifecycle behavior are not yet verified.

### Tab S9 smoke test

On Android 16 in the existing QA profile, debug APK SHA-256
`67a8ecffe0f559015762564d5ab6cc5284bdd3b848f1047a85817d9e57af31e4` launched
the existing QA-only Muramasa Rebirth North American build. Two full frames
taken three seconds apart matched during manual pause. Touch Resume and an
injected controller Confirm dismissed the hold. Injected Start was not
consistent, so physical controller coverage is pending.

The original QA build hid the separate game task from Recents and Library
Play could start a fresh session after Home. With that exclusion removed,
Recents and Library Play both returned to the same activity and displayed
Resume. Screen sleep and wake also retained the same paused activity. These
are observations during the intro/title sequence, not proof of audio
silence, in-game clock behavior, or save reload during gameplay.

### Active gameplay follow-up

Same APK and QA profile: started a fresh Momohime game and reached playable
movement in the Sagami forest. While manually paused, movement and attack
inputs left the captured frame unchanged, and the app's playtime ledger
did not advance over the hold. The next logged segment counted about three
seconds after Resume, not the preceding hold. After Resume, verified movement
and a jump with touch controls. The game was left paused in QA. Title-specific
save time, audible output, and a physical controller were not independently
measured.

### In-game clock and audio follow-up

Same QA APK and Sagami gameplay scene. Muramasa’s status-screen Time showed
2 minutes before and after 72 seconds of Vita Native pause. It advanced to
3 minutes during the 67-second unpaused comparison. The in-game display
has minute resolution; this does not measure frame-level clock accuracy.

A 34-second local, duplicated playback capture used no microphone and did
not redirect output or change device volume. At 48 kHz stereo, ten complete
one-second windows in the pause had zero-valued samples. Both the preceding
and following unpaused windows had nonzero game audio. Left the game paused
on the QA profile. The user subsequently confirmed that Resume worked with a physical
controller on the Tab S9. Start-specific behavior and save reload were not verified.

### Capture labels and save/reload follow-up

On the same Tab S9 QA profile, QA APK SHA-256
`7fdf947d1ad25907ff0f0347997ec59bc9056f1cc5e4d6d150d88e588cbd8750`
passed signature and 16 KiB alignment checks. The Android capture menu
displayed Screenshot to gallery and Start / stop silent clip (5 min)
without keyboard suffixes. Native Quick Settings displayed Capture frame
without an F12 suffix. Keyboard bindings were not changed or retested.

From a copy of the QA checkpoint, Momohime saved in empty slot 3 at the
Hida shrine. The game confirmed the write. Manual pause and touch Resume
worked; the regular Exit action returned to the QA library. After relaunch,
slot 3 was still present, and loading it returned Momohime to the same Hida
shrine. The main save file hash was unchanged between exit and reload.
Original QA slots and personal saves were not overwritten.
