# DualSense touchpad QA

The touchpad is not mapped to Vita touch yet. On a **debuggable** launcher, open **Settings → Developer → Diagnostics → Check DualSense touchpad**. The screen observes Android events only while it is open. It does not store coordinates or device identifiers, request raw USB access, or send anything.

## One controller, two connections

1. Disconnect other pointers and connect one DualSense over Bluetooth. Open the check, press a face button, then touch, slide, and lift without clicking the pad. Repeat with two fingers. Note the yes/no results for recognized input, touchpad advertised, press/move/lift, X/Y ranges, two contacts, and pointer-only events.
2. Close the check. Repeat with Bluetooth disconnected and the same controller connected over USB. Reopen to clear the previous observations.
3. Repeat on a second Android version or device before making a compatibility claim. An ordinary phone touchscreen or mouse must not produce a recognized DualSense contact result.

[Android documents absolute touchpad input](https://developer.android.com/reference/android/view/InputDevice#SOURCE_TOUCHPAD), but the event must actually arrive as a recognized Sony touchpad with usable ranges. A controller button, generic pointer, or advertised input source does not prove that Android delivers usable finger contacts. [SDL's DualSense HID driver](https://github.com/libsdl-org/SDL/blob/release-3.4.16/src/joystick/hidapi/SDL_hidapi_ps5.c) can decode two fingers when its HID backend receives the reports; that does not establish that the current Android runtime uses that backend on either connection.

## Before wiring it into a game

Require observed press, move, and lift events with usable ranges from the same recognized device and source on the actual device under test. A later mapper should explicitly select front or rear touch per game, release all held contacts on pause/disconnect/surface changes, avoid creating contacts from generic pointers, and keep existing touch controls as the fallback. Only promise transports and devices that passed the check.
