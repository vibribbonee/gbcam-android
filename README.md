# CamDump

Get your Game Boy Camera photos onto an Android phone over USB, using a **GBxCart RW** cart reader.

It does what the GB Camera tools in [FlashGBX](https://github.com/Lesserkuma/FlashGBX) do, on your phone:

- Read all 30 album photos, plus the Game Face and Last Seen Image
- Show or hide photos marked as deleted
- Color palettes: Grayscale, Original Game Boy, Super Game Boy, the three Game Boy Color palettes, and a custom palette you edit yourself
- Save at 1×–10× with sharp pixels (nearest-neighbour), with or without a frame (plain border, or your own frame picture of 160×144 or larger)
- Save one photo or all of them to `Pictures/CamDump`, or share a photo
- **Delete all photos** on the camera (frees all 30 slots and keeps your Game Face and settings)
- **Erase all save data**, the same as FlashGBX's "Erase cartridge save data"
- Save a `.sav` backup, open a `.sav` file without the reader, or write a `.sav` back to the camera

Before every delete, erase or write, CamDump saves a full backup of the camera to `Download/CamDump`. Writes are read back and checked.

## What you need

- A GBxCart RW v1.4 or v1.4a/b/c running Lesserkuma's firmware. FlashGBX installs it the first time you connect the reader on a computer and accept the firmware update. The original insideGadgets firmware isn't supported.
- An Android 10+ phone with USB OTG, and a USB OTG cable or adapter
- A Game Boy Camera (Pocket Camera) cartridge

## Use

1. Plug the GBxCart RW into the phone with the camera inserted.
2. Open CamDump and tap **Read photos from camera**. Allow USB access when Android asks.
3. Choose a palette, a scale and a frame, then **Save all**, or tap a photo to save or share it.

Delete, erase, `.sav` backup and `.sav` restore are in the ⋮ menu.

## Build

```
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.

## Credits and license

The USB protocol, save layout, palettes and erase pattern come from [FlashGBX](https://github.com/Lesserkuma/FlashGBX) by Lesserkuma. That makes this a derived work, so it is licensed under GPL-3.0 like FlashGBX (see `LICENSE`). USB serial uses [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT).

Game Boy and Game Boy Camera are trademarks of Nintendo. This project is not affiliated with Nintendo, insideGadgets or Lesserkuma.
