# Controller mapping feedback

Manual button choices identify other actions using the same button and still allow intentional sharing. Button capture previews all affected actions before an automatic swap, including any actions that become unassigned when more than one action shares a button. Cancel writes nothing. Confirm rechecks that the effective mapping and active profile have not changed. Capturing an unused button continues to change only the chosen action.

The read-only review lists shared bindings for the selected scope and counts Android gamepad/joystick entries and their advertised touchpad source. It does not infer actual contacts, a player slot, USB vs Bluetooth, or any new DualSense touchpad mapping. Android may expose capability sources separately from delivered events; see the [InputDevice reference](https://developer.android.com/reference/android/view/InputDevice#getSources()). No device names, hardware IDs, or event history are recorded.

PC fixtures cover duplicates, no-op capture, assigning a free button, and the complete multi-action swap plan. Touch interaction, button capture on actual hardware, and controller reconnect are still part of the parked Android pass.
