# CamDump: notes for the next AI

Read this before you change anything. It covers what the app is, how the pieces fit, the hardware facts learned the hard way, what has been tried on real hardware and what hasn't, and the open question about read speed.

## What it is

CamDump is an Android app (package `dev.vibribbonee.camdump`, Kotlin + Jetpack Compose, minSdk 29, targetSdk 36). It reads Game Boy Camera saves through a **GBxCart RW** cart reader plugged in over USB OTG, shows the 30 album photos (plus Game Face and Last Seen Image), saves or shares them as PNGs, edits the camera's album (delete, recover, erase), and prints to Brother QL / PT label printers or an Epson TM-T70II receipt printer over Wi-Fi or USB.

It is a GPL-3.0 port of the GB Camera parts of FlashGBX (USB protocol, save layout, palettes, erase pattern, the FlashGBX frame). See README "Credits and license" and keep crediting it.

The app updates itself: it checks the latest GitHub release of `vibribbonee/gbcam-android` and installs the APK attached to it. Versions are compared numerically (0.2.10 > 0.2.9).

## Ground rules for this repo

- **Public repo, no real data.** No real names, photos, `.sav` files, addresses, IPs, Wi-Fi names, printer serials or MAC-based printer names (`BRN…`) in code, tests, commits or READMEs. Tests use made-up data. Grep the diff before every push.
- **Stands alone.** Don't mention other projects or anyone's home setup. Examples stay generic.
- **Devices move.** Printers are found by mDNS name and remembered by name, never by a fixed IP. Keep it that way.
- **User-facing text** is plain, short and friendly. Sentence case, no jargon in the UI.
- **Opt-in for anything that changes output or feels intrusive** (print grid, haptics, sounds default off).
- Never install or run downloaded third-party APKs (for example Brother's own app) to "see how they do it". Read docs or public protocol libraries instead.

## Build, test, release

```
./gradlew testDebugUnitTest assembleRelease
```

- APK: `app/build/outputs/apk/release/app-release.apk`.
- Release signing reads `~/.camdump/signing.properties` (storeFile, storePassword, keyAlias, keyPassword). Without it the release build is unsigned. Every release must be signed with the **same key**, or the in-app updater can't install over the old version.
- CI (`.github/workflows/test.yml`) runs the unit tests.
- **Release flow:** bump `versionCode` and `versionName` in `app/build.gradle.kts` → test + build → commit → push to `main` → `gh release create vX.Y.Z <apk> --latest` → check that the release asset's sha256 digest equals the local `shasum -a 256` of the APK. The updater only sees releases marked latest.
- `tools/check_print_jobs.py` compares CamDump's Brother jobs with the brother_ql / ptouch Python libraries. `tools/make_pixel_font.py` rebuilds the pixel font.

## Source map (`app/src/main/java/dev/vibribbonee/camdump/`)

| File | What it does |
|---|---|
| `GbxCart.kt` | GBxCart RW serial protocol (Lesserkuma firmware only). Opens the CH340 at 1 Mbaud, sets variables, reads/writes cart RAM in 64-byte transfers with retries. Powers the cart off in `close()`. |
| `UsbAccess.kt` | Finds the reader, asks USB permission, wraps usb-serial-for-android as the `Port` the protocol code uses. |
| `CameraCart.kt` | Camera-level operations on top of `GbxCart`: `checkCamera`, `readSave` (128 KB, 16 banks of 8 KB in 512-byte steps with progress), `writeSave` (write + full read-back verify), `writeAlbum` (both album copies, verified), `readRange` / `writeRange` (small reads/writes inside one bank), `deleteAllPhotos`, erase. |
| `CameraSave.kt` | Parses a 128 KB save: photos, album order, deleted flags, Game Face, Last Seen. Builds new album blocks: `albumWithout(slots)`, `albumWith(slot)`, `withAlbum(block)`, `withSlotWiped(slot)`. |
| `PhotoRenderer.kt` | 2bpp tiles → bitmaps, palettes, scale, frames (FlashGBX frame, "My border" maker, custom frame image). |
| `LcdRenderer.kt` | "Game Boy screen" look: dot grid, ink bleed, shadow, reflector grain, edge shade (bezel). |
| `GbLook.kt`, `PixelFont.kt` | The app's own Game Boy theme (palette colours, pixel font, pixel shapes and controls). |
| `CamViewModel.kt` | All state and actions: reading, saving, sharing, album edits, undo, printing, prefs, sounds/haptics, the charge-up while loading, delete/recover animations' state. |
| `CamScreen.kt` | Main screen: reader card, palette strip, album grid with selection mode, photo viewer (zoom + quick effect chips), print dialog, printers dialog, confirm dialogs, the explosion / stamp / revive / shockwave animations. |
| `SettingsScreen.kt` | Settings in 4 pages (Pictures, Printing, App, Cartridge), the "Shading, grid & grain" quick sheet, live preview. |
| `PrintJobs.kt` | Raster jobs for Brother QL, Brother PT and ESC/POS; ordered (Bayer) dithering; fill width; print grid; Smooth mode helpers. |
| `PrinterNet.kt` | mDNS discovery, TCP 9100 printing, remembered printers. |
| `UsbPrinter.kt` | USB printing and Brother USB status read (`ESC i S`). |
| `MediaDetect.kt` | Which roll/tape is loaded: Brother status bytes over USB, SNMP `prtInputMediaName` over Wi-Fi (tiny hand-written SNMPv1 GET). |
| `SoundFx.kt`, `Haptics.kt` | Synthesised chiptune sounds and matching vibration patterns per `Sfx`. Both opt-in. |
| `Storage.kt` | PNGs to `Pictures/CamDump`, backups to `Download/CamDump`, share files through the FileProvider. |
| `Updater.kt` | Self-update from GitHub releases. |

Tests live in `app/src/test/...` (save parsing, frames, protocol framing, LCD preview, media detection, print grid/fill/smooth, updater versions).

## Hardware and format facts

### GBxCart RW
- Needs Lesserkuma's firmware (FlashGBX installs it). The original insideGadgets firmware isn't supported.
- CH340 USB-serial, VID 0x1A86 PID 0x7523, 1 000 000 baud, **no flow control**.
- Reads and writes go in **64-byte transfers** (`MAX_READ` / `MAX_WRITE` in `GbxCart.kt`). This matches FlashGBX's limit for this reader at 1 Mbaud without flow control. See "Open question: read speed" below.
- A missing byte means the data was lost, not that it's late: each 64-byte transfer gets 300 ms, then the line is drained, the address set again and the chunk re-read (up to 4 tries).
- `close()` sends cart power off after every job, so pulling the cart out while CamDump is idle is safe. Don't pull it during a read or write.

### Game Boy Camera save (128 KB, 16 banks of 8 KB)
- Album state block at `0x11B2`, with a second copy at `0x11D7`. 37 bytes each: 30 order bytes (one per slot: position in the album, or `0xFF` = deleted/free), the text "Magic", and a 2-byte checksum. `CameraSave.albumBlock` builds it; the checksum format was matched against a real camera's stored value.
- Photo slot `s` starts at `0x2000 + s × 0x1000`: picture (0xE00) + thumbnail, 0xF00 bytes, then an info block.
- **Deleting a photo only changes the album list.** The picture stays in its slot until the camera reuses it for a new photo. That's why "Show deleted photos", Undo and Recover work.

### Brother printers
- QL-710W over Wi-Fi ignores `ESC i S` on TCP 9100. Media name comes from SNMPv1 (community `public`), OID `1.3.6.1.2.1.43.8.2.1.12.1.1`, for example `62mm / 2.4"`. This is what Brother's own app does.
- Over USB, `ESC i S` returns 32 bytes: byte 10 = width (mm), 11 = media type (`0x0B` = die-cut), 17 = length.
- 62 mm roll: 696 printable dots. A 160-pixel picture at 4 dots per pixel = 640 dots.

## How the main features work

### Reading
`CameraCart.readSave` reads all 128 KB (about 6 s, see below), with a progress callback. While it loads, the app plays a "charge-up": sound and haptics that rise in pitch/strength with progress, and a release hit at the end.

### Album edits: what each action writes

| Action | Writes | Checks first |
|---|---|---|
| Delete (one, selected, all) | album list (74 bytes, both copies) | album list unchanged; each photo's picture unchanged (skipped for "delete all") |
| Undo (snackbar after a delete) | the previous album list | album + pictures unchanged |
| Recover | album list with the slot added; if the camera changed, the phone's copy of the photo into a free slot first, then a full re-read | see below |
| Delete forever | that slot's picture + thumbnail overwritten (0xF00 bytes) | album + picture unchanged |
| Erase all save data | everything | optional backup checkbox (off by default) |
| Write .sav | everything, then full verify | |

- The checks exist so CamDump never acts on a stale view: if the cart was taken out and photos were taken or deleted on the Game Boy, the album list or the picture differs and CamDump stops with "The photos on the camera changed since they were read. Read them again, then try once more."
- The picture check covers the one case where the album list comes out identical (last photo deleted, new one taken into the same slot).
- **Recover from the phone's copy:** if the album or the photo's picture changed, the phone still has the photo from the last read. It's written into a free slot (preferring slots that were empty at the last read, so no other deleted picture is overwritten when it needn't be), added to the camera's current album, and then the whole save is read again because the phone's copy is out of date.
- Deletes don't make backups anymore (the user asked: if you delete it you've already saved it). Erase has an optional backup checkbox.
- **Not yet confirmed on a real Game Boy:** that the Game Boy accepts an album list written by CamDump (the checksum matched a real camera's, so it should), and the free-slot recovery path. If someone reports an odd album on the Game Boy, start there.

### Album UI
- Long-press a photo to start selecting; taps add/remove. Selected photos shrink with a ring and ✓ badge in the theme colours. The bar offers Save, Share, Print, and Recover (for deleted ones) / Delete (for the rest). Back or Cancel leaves selection.
- Animations (in `CamScreen.kt`, timing constants `EXPLODE_MS`, `REVIVE_MS` in `CamViewModel.kt`):
  - **Stamp** (normal delete): a huge spinning red X flies in and slams onto the photo at 35 % of the animation, the photo is squashed and kicked instantly, greys out, then drops away. With "Show deleted photos" on it stays crossed out in place instead.
  - **Explosion** (delete forever, erase): shake, flash, shrink, palette-coloured shards.
  - **Shockwave** (both): starts at the impact frame, travels at `WAVE_SPEED_DP`; each photo is flung away from the hit when the wave reaches it (closer = sooner and harder) and springs back with a damped wobble.
  - **Revive** (recover/undo): the photo lifts off with a shadow, bobs while a light beam and sparkles heal it, then settles.
- Photo viewer: pinch / double-tap zoom, quick chips (Screen, Shadow, Bold grid, Grain, Edge shade, Frame), Print, Save, Share, and Recover / Delete forever for deleted photos.

### Printing
- Pipeline in `PrintJobs.kt`: the photo is rendered, scaled to whole dots per pixel, then ordered-dithered (Bayer). Darkness is a gamma step (`[1.9, 1.5, 1.25, 1.0, 0.8]`).
- **Fill width:** doesn't stretch (stretching made uneven "mixels"). It trims up to 16 border pixels so each pixel gets one more whole dot (for example 5 dots per pixel → 139 pixels wide on 62 mm).
- **Print grid** (opt-in, off in Smooth): a dotted line between pixels (every other dot), with a tone boost so the print isn't washed out. Only offered when there are at least 4 dots per pixel.
- **Smooth prints:** prints the Game Boy screen look at scale 5 with fine dithering. Edge shade is always off for prints (it greyed the border, which shrank the picture and broke the white-side crop). Near-white becomes clean white (`cleanWhites`), and with Fill width the white sides are cropped (`cropWhiteSides`).
- The print dialog detects the loaded roll (SNMP or USB status), shows a preview with zoom, and opens printer setup when no printer is set up yet.

## Tested on real hardware vs not

Tested: reading, saving, sharing, deleting on the reader, printing on a QL-710W over Wi-Fi (plain, grid, fill, Smooth), SNMP roll detection, self-update, sounds.

Not yet tested on real hardware: the Game Boy accepting CamDump's album edits, recover / delete forever / free-slot recovery on a real cart, haptics feel, zoom gestures, USB status detection on a QL, the PT-E550W and its detection, die-cut label names.

## Backlog

- **Combine R/G/B:** merge three photos taken through red, green and blue filters into one colour picture (people do this with filter gels on the camera). GBxCAM-Viewer's `rgb_merge.rs` is a reference for the method.
- **Faster first read:** see below.
- README is user-facing; keep it in sync when features change.

## Open question: read speed (explain this to the user before changing it)

The first read takes about 6 seconds. The user asked whether it can be faster; **they haven't decided yet. Explain the trade-off below and ask whether they want to try it before you change anything.**

**Why it's 6 s.** The save is 128 KB. CamDump asks the reader for it 64 bytes at a time, so a full read is about 2 048 request/response round trips. The bytes themselves are quick: at 1 Mbaud the serial line moves about 100 KB/s, so the data alone is roughly 1.3 s. The rest is per-request overhead: each round trip pays for a USB write, the reader's turnaround and a USB read, about 2–3 ms each, and that repeats 2 048 times.

**What "bigger chunks" means.** Ask for more bytes per request (for example 256 or 512 instead of 64), so there are 4–8× fewer round trips. In theory the read could drop to roughly 1.5–2.5 s. The change itself is small: `MAX_READ` in `GbxCart.kt`, plus `CHUNK_TIMEOUT_MS` scaled to the size.

**Why it's 64 today.** FlashGBX, which the protocol comes from, limits this reader to 64-byte save reads at 1 Mbaud because the line has **no flow control**: if the phone doesn't pull bytes off the CH340 fast enough, its small buffer overflows and bytes are silently lost. 64 bytes fit comfortably. Bigger transfers might work fine on one phone and drop bytes on another (Android USB scheduling varies, hubs add latency).

**What can go wrong and how to make it safe.** Missing bytes already show up as a timeout and trigger a retry, so a lost chunk is caught. The worry would be a read that comes back short and gets retried over and over (slower than today) or, worse, a corrupted chunk that isn't caught. A safe version would:
1. Try the bigger size, and fall back to 64 for the rest of the session at the first timeout.
2. Keep writes at 64 (writes are verified anyway, and deleting no longer needs big writes).
3. Optionally check a full read against a second read of the album area, or keep an "it worked" flag per reader so a failing setup never retries big chunks.
4. Be tested on the real reader, several full reads in a row, comparing the result byte-for-byte with a 64-byte read.

Another option is pipelining: sending the next request before the previous response has fully arrived, which hides the turnaround without bigger buffers. It's more complex and has the same overflow risk.

**Ask the user:** do they want to try bigger chunks with automatic fallback to 64? Tell them plainly that it's a measured experiment, not a sure win, and that it needs a few test reads on their reader.
