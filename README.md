# DroidBrew

Stream your Android screen to a Nintendo 3DS. The 3DS also sends its buttons and
sticks back to Android as a PlayStation-style controller.

![DroidBrew](docs/qr-cia.png)

- Works on **Old 3DS, Old 3DS XL, 2DS, New 3DS, New 3DS XL and New 2DS XL**.
- **New 3DS:** the C-stick moves the camera.
- **Old 3DS (no C-stick):** the bottom screen becomes a touch camera pad.
- The bottom screen also shows a short tutorial.
- Tap the **MODE** button to switch between controller and touch controls.

## How it connects

The **3DS is the client**. It opens two sockets to the phone:

- port 5000 for the video (phone to 3DS)
- port 5001 for the buttons (3DS to phone)

So you type the **phone's IP** on the 3DS, not the other way around. The Android
app shows that IP at the top of its screen.

## Why the picture is small

The Old 3DS has no hardware H.264 decoder. Only the New 3DS has one (the MVD).
So DroidBrew sends Motion JPEG in a 400x240 frame and decodes it in software.
That is the only way to get a live picture on every 3DS model.

Expected speed on a clean 2.4 GHz Wi-Fi: about 8 to 15 frames a second on an Old
3DS, and a little more on a New 3DS. Use it for menus, turn-based games and video
that does not need fast reactions.

## 1. Install the Android app

Download `DroidBrew.apk` from the newest release and install it. The Android app
needs **root** for the controller. Root lets it open `/dev/uinput` and make a
virtual pad that Android sees as a Sony `Wireless Controller` (vendor `0x054c`,
product `0x09cc`, DualShock 4 ids). Without root the picture still works, but
Android gets no pad input.

## 2. Install the 3DS app

You need custom firmware (Luma3DS) and [FBI](https://github.com/Steveice10/FBI).

The release has two files. Use the **CIA**: it installs like a normal app, gets a
Home Menu icon and does not need the Homebrew Launcher.

### The CIA, with a QR code (easy)

1. Start **FBI** on the 3DS.
2. Go to **Remote Install**, then **Scan QR Code**.
3. Scan the QR code in `docs/qr-cia.png` (also shown at the top of this page).
4. Say yes. FBI downloads `DroidBrew.cia` and installs it.
5. Close FBI. **DroidBrew** is now on the Home Menu.

The QR code points at the newest release:

```
https://github.com/wgsgmilo-bit/DroidBrew/releases/latest/download/DroidBrew.cia
```

### The 3DSX file, with a QR code

This one needs the Homebrew Launcher instead of the Home Menu.

1. Start **FBI**, then **Remote Install**, then **Scan QR Code**.
2. Scan `docs/qr-3dsx.png` and say yes.
3. Start **DroidBrew** from the Homebrew Launcher.

The QR code points at:

```
https://github.com/wgsgmilo-bit/DroidBrew/releases/latest/download/DroidBrew.3dsx
```

### By hand

Copy `DroidBrew.cia` to the SD card and install it with FBI, or copy
`DroidBrew.3dsx` to `sdmc:/3ds/DroidBrew/DroidBrew.3dsx` and start it from the
Homebrew Launcher.

## 3. Connect

1. Put the phone and the 3DS on the same 2.4 GHz Wi-Fi network.
2. Open the Android app. It shows **Phone IP: 192.168.x.x**.
3. Press **Start streaming** and allow screen capture.
4. Start **DroidBrew** on the 3DS.
5. Press **SELECT** on the 3DS and type the phone IP.
6. The picture starts when the two connect. The bottom screen shows the link
   state and the frame rate.

## Controls

| 3DS | Android (PS4 pad) |
| --- | --- |
| A / B / X / Y | Cross / Circle / Square / Triangle |
| L / R | L1 / R1 |
| ZL / ZR | L2 / R2 |
| SELECT | Share |
| START | Options |
| D-pad | D-pad |
| Circle Pad | Left stick |
| C-stick or touch pad | Right stick (camera) |
| X button | Switch mode |
| SELECT | Set the phone IP |
| START | Quit |

Tap **MODE** on the bottom screen to switch between the C-stick and the touch
camera pad. The touch pad is the lower part of the bottom screen. Push your thumb
away from the middle to turn the camera.

## Build the 3DS app

Install devkitPro with the 3DS packages, then:

```sh
export DEVKITPRO=/opt/devkitpro
export DEVKITARM=$DEVKITPRO/devkitARM
sh tools/fetch_deps.sh
cd 3ds
make
```

This writes `3ds/DroidBrew.3dsx`.

To also build the installable `.cia`, get [makerom](https://github.com/3DSGuy/Project_CTR/releases)
for your system and run:

```sh
cd 3ds
make cia MAKEROM=/path/to/makerom
```

The package settings (title, unique id, service access) are in `3ds/app.rsf`,
the icon is `3ds/icon.png`.

## Build the Android app

You need JDK 17, the Android SDK (platform 34, build-tools 34) and the NDK.

```sh
cd android
gradle assembleDebug
```

The APK lands in `android/app/build/outputs/apk/debug/app-debug.apk`.

## Network protocol

Video, TCP port 5000. The 3DS connects first, then the phone sends:

```
3DS  -> 4 bytes  "DBR1"
phone -> u32 length, u16 width, u16 height (little endian)
      -> JPEG bytes
```

Input, TCP port 5001, 3DS to phone, 60 times a second:

```c
struct __attribute__((packed)) {
    u16 buttons;   // DB_BTN_* bits
    s16 lx, ly;    // circle pad, -32767..32767, +Y is up
    s16 rx, ry;    // C-stick or touch camera
    u8  mode;      // 0 controller, 1 touch
    u8  flags;     // bit 0: touching
    s16 tx, ty;    // touch position
    u16 seq;
};
```

The 18 byte size is checked at compile time on the 3DS side.

## Credits

- JPEG decode: [jpgd](https://github.com/richgel999/jpeg-compressor) by Richard
  Geldreich (public domain / Apache 2.0).
- 3DS library: [libctru](https://github.com/devkitPro/libctru).
- Installer: [FBI](https://github.com/Steveice10/FBI) by Steveice10.

## License

MIT. See `LICENSE`.
