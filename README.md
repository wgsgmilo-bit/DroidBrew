# Android Homebrew Mirror

Stream your Android phone screen to a Nintendo 3DS and play with the 3DS buttons.

- `3ds/` is the 3DS homebrew app (`.3dsx` and installable `.cia`).
- `android/` is the Android app (APK) that captures the screen and turns 3DS input into taps and swipes.
- GitHub Actions builds everything on every push and publishes it to the **Latest build** release,
  together with a QR code for installing the CIA with FBI.

## Install

1. **Phone:** download `AndroidHomebrewMirror.apk` from the latest release and install it.
2. **3DS:** either put `AndroidHomebrewMirror.3dsx` in `sdmc:/3ds/` and run it from the Homebrew Launcher,
   or open FBI, choose *Remote Install*, then *Scan QR Code* and scan `FBI-QR-AndroidHomebrewMirror.png`.

## Use

1. Phone: open the app, tap **Start streaming** and allow screen capture. It shows the phone's IP address.
2. Phone: tap **Turn on 3DS controls** and enable the accessibility service.
3. 3DS: open the app, press **X**, type the IP address, press **A**. Phone and 3DS must be on the same Wi-Fi.
4. Open your game, then tap **Place the controls on your game** and drag the circles onto the game's on-screen
   buttons, joystick and camera area. Tap **SAVE**.

## Controls on the 3DS

| 3DS | Sent as |
| --- | --- |
| Circle Pad | left stick (move) |
| C-Stick (New 3DS) | right stick (camera) |
| A B X Y, D-Pad, L, R, START | the same buttons |
| ZL, ZR (New 3DS) | ZL, ZR |
| SELECT | switch the bottom screen between **Controller controls** and **Touch controls** |
| Bottom screen in touch mode | drag inside the box to move the camera (works on old 3DS too) |
| L + R + START + SELECT | disconnect |

## Limits

- Video is 400x240 JPEG over Wi-Fi: expect roughly 10 to 20 frames per second, no sound.
- Android cannot see the 3DS as a real gamepad, so controls are tapped onto the screen by an accessibility
  service. Place the circles to match each game's on-screen controls.

## Protocol (port 5555, TCP, little endian)

- Phone to 3DS: `u32 0x4D4D4841`, `u32 length`, then a 400x240 JPEG.
- 3DS to phone: 16 byte packet `0xA5, flags, u16 buttons, s8 lx, ly, rx, ry, u16 touchX, u16 touchY, u8 touching, 3 reserved`.
