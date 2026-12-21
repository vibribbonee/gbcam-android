# GBCam Manager: notes for the next AI

Read this before you change anything. It covers what the app is, how the pieces fit, the hardware facts learned the hard way, what has been tried on real hardware and what hasn't, and the open question about read speed.

## What it is

GBCam is an Android app (package `dev.vibribbonee.camdump`, Kotlin + Jetpack Compose, minSdk 29, targetSdk 36). It reads Game Boy Camera saves through a **GBxCart RW** cart reader plugged in over USB OTG, shows the 30 album photos (plus Game Face and Last Seen Image), saves or shares them as PNGs, edits the camera's album (delete, recover, erase), and prints to Brother QL / PT label printers or an Epson TM-T70II receipt printer over Wi-Fi or USB.

It is a GPL-3.0 port of the GB Camera parts of FlashGBX (USB protocol, save layout, palettes, erase pattern, the FlashGBX frame). See README "Credits and license" and keep crediting it.

The app updates itself: it checks the latest GitHub release of `vibribbonee/gbcam-android` and installs the APK attached to it. Versions are compared numerically (0.2.10 > 0.2.9).

Renamed from CamDump in 0.2.25: the full name is `APP_NAME` ("GBCam Manager"), the launcher label is "GBCam". The package ID stays `dev.vibribbonee.camdump` so the updater keeps installing over old versions; don't change it. Older saves are in `Pictures/CamDump` and `Download/CamDump`.

## Ground rules for this repo

- **Public repo, no real data.** No real names, photos, `.sav` files, addresses, IPs, Wi-Fi names, printer serials or MAC-based printer names (`BRN…`) in code, tests, commits or READMEs. Tests use made-up data. Grep the diff before every push.
- **Nintendo:** no Nintendo logos, wordmark styling or sounds anywhere (the intros use the user's text and our own chimes). Naming Game Boy / Game Boy Camera to say what the app works with is fine; the README has a "not affiliated" note.
- **Stands alone.** Don't mention other projects or anyone's home setup. Examples stay generic.
- **Devices move.** Printers are found by mDNS name and remembered by name, never by a fixed IP. Keep it that way.
- **User-facing text** is plain, short and friendly. Sentence case, no jargon in the UI. **Keep it short** (the owner: the app shouldn't "yap"): setting subtitles a few words, dialog notes and messages one short line, or none if the label says it. Explanations go in the README, not the UI.
- **Opt-in for anything that changes output or feels intrusive** (print grid, haptics, GB mode default off).
- **GB mode** is one switch for the Game Boy theme, sounds (with its own "Sounds" mute under it) and the intro (it replaced separate "Game Boy look" and "Sound effects" switches; either old pref being on turns it on). Off, the plain theme takes its accents from the palette (`paletteAccentScheme`) and a short plain splash plays (`PlainIntro.kt`, pref `plainIntro`). The screen grid (`Modifier.screenGrid()`, on by default) goes on the main screen and every pop-up; photos carry `Modifier.noGrid()` so they're cut out. Icons in GB mode are hand-drawn 7×7 (`PixelIcons.kt`, swapped in by `GbIcon` / `SmallIcon`). **One pixel size (no mixels):** `LocalScreenGrid` is always set in GB mode (`show` = whether the grid is drawn); every text style is 1 cell per font pixel, and icons, `PixelTitle` and `FontGlyph` use the same cell. Photos on screen use `evenPixels` (blow up ×k nearest, draw with FilterQuality.Low) so their pixels come out even at uneven scales. The launcher icon follows GB mode: two activity aliases (`LauncherRetro`, `LauncherModern`), switched by `LauncherIcon.apply`; the modern one is `ic_launcher_modern` (hand-written vectors).
- **One system, one place.** Don't build a second version of something that exists (two grids with their own selection, two share paths, two copies of a dialog): share the code. Each control lives in one place; Settings holds only what the photo viewer doesn't.
- **Names:** the Game Boy Camera cart is "the cartridge" in the UI (page Cartridge, "Read cartridge", "Put on cartridge"); "Camera" is only the Live View page; `.sav` files are "backups". Titles are bold in GB mode with a real pixel bold font (`pixel5x7_bold.ttf`, `tools/make_pixel_font.py --bold`: never let Android fake bold the pixel font).
- Never install or run downloaded third-party APKs (for example Brother's own app) to "see how they do it". Read docs or public protocol libraries instead.

## Build, test, release

```
./gradlew testDebugUnitTest assembleRelease
```

- APK: `app/build/outputs/apk/release/app-release.apk`.
- Release signing reads `~/.camdump/signing.properties` (storeFile, storePassword, keyAlias, keyPassword). Without it the release build is unsigned. Every release must be signed with the **same key**, or the in-app updater can't install over the old version.
- CI (`.github/workflows/test.yml`) runs the unit tests.
- **Release flow:** bump `versionCode` and `versionName` in `app/build.gradle.kts` → test + build → commit → push to `main` → `gh release create vX.Y.Z <apk> --latest` → check that the release asset's sha256 digest equals the local `shasum -a 256` of the APK. The updater only sees releases marked latest.
- `tools/check_print_jobs.py` compares GBCam's Brother jobs with the brother_ql / ptouch Python libraries. `tools/make_pixel_font.py` rebuilds the pixel font; `tools/make_icon.py app/src/main/res` redraws the launcher icon (a pixel Game Boy Camera silhouette, our own drawing).

## Source map (`app/src/main/java/dev/vibribbonee/camdump/`)

| File | What it does |
|---|---|
| `GbxCart.kt` | GBxCart RW serial protocol (Lesserkuma firmware only). Opens the CH340 at 1 Mbaud, sets variables, reads/writes cart RAM in 64-byte transfers with retries. Powers the cart off in `close()`. |
| `UsbAccess.kt` | Finds the reader (GBxCart RW / GBFlash / Joey Jr by USB IDs), asks USB permission, wraps usb-serial-for-android as the `Port` the protocol code uses. |
| `CameraCart.kt` | Camera-level operations on top of `GbxCart`: `checkCamera`, `readSave` (128 KB, 16 banks of 8 KB in 512-byte steps with progress), `writeSave` (write + full read-back verify), `writeAlbum` (both album copies, verified), `readRange` / `writeRange` (small reads/writes inside one bank), erase. |
| `CameraSave.kt` | Parses a 128 KB save: photos, album order, deleted flags, Game Face, Last Seen. Builds new album blocks: `albumWithout(slots)`, `albumWith(slot)`, `withAlbum(block)`, `withSlotWiped(slot)`. |
| `PhotoRenderer.kt` | 2bpp tiles → bitmaps, palettes, scale, frames (FlashGBX frame, "My border" maker, custom frame image). |
| `LcdRenderer.kt` | "Game Boy screen" look: dot grid, ink bleed, shadow, reflector grain, edge shade (bezel). |
| `GbLook.kt`, `PixelFont.kt` | The app's own Game Boy theme (palette colours, pixel font, pixel shapes and controls). The 5×7 font is hand-drawn, including its symbols; it works by code point, so emoji glyphs (💡 🔒 🐟) count as one letter (`PixelFont.length`, `takeLetters` in the border editor). |
| `CamViewModel.kt` | All state and actions: reading, saving, sharing, album edits, undo, printing, prefs, sounds/haptics, the charge-up while loading, delete/recover animations' state. |
| `CamScreen.kt` | Main screen: reader card, palette strip, album grid with selection mode, photo viewer (zoom + quick effect chips), print dialog, printers dialog, confirm dialogs, the explosion / stamp / revive / shockwave animations. |
| `PhotoGrid.kt` | What the Album and Library share: `PhotosHeader` (Save all / Share all), `SelectionBar` (Save, Share, Print + each page's own actions), `sharePhotos` (the only share path, also used by the viewer). |
| `SettingsScreen.kt` | Settings grouped by what they affect: Look & sound, Palettes & frames (colour editing, your own frame image, live preview), Printers (opens printer setup directly, no page), Camera cartridge, Updates & about (version, updates, credits). Things you see change stay where you see them: palette/frame/size/screen look in the viewer, print options in the print dialog, camera levels on the Camera page. |
| `PrintJobs.kt` | Raster jobs for Brother QL, Brother PT and ESC/POS; ordered (Bayer) dithering; fill width; print grid; Smooth mode helpers. |
| `PrinterNet.kt` | mDNS discovery, TCP 9100 printing, remembered printers. |
| `UsbPrinter.kt` | USB printing and Brother USB status read (`ESC i S`). |
| `MediaDetect.kt` | Which roll/tape is loaded: Brother status bytes over USB, SNMP `prtInputMediaName` over Wi-Fi (tiny hand-written SNMPv1 GET). |
| `SoundFx.kt`, `Haptics.kt` | Synthesised chiptune sounds and matching vibration patterns per `Sfx`. Both opt-in. Sounds are unipolar like the hardware, rendered at 4×, then the DMG's DC-blocking capacitor (charge 0.999958 per 4.19 MHz cycle) and a soft ~7.5 kHz low-pass (`SoundFx.filter`). |
| `Storage.kt` | PNGs to `Pictures/GBCam`, backups to `Download/GBCam`, share files through the FileProvider. |
| `Updater.kt` | Self-update from GitHub releases. |
| `ModeSwitch.kt` | Switching GB mode (`vm.switchGbMode`): the screen is recorded (`rememberGraphicsLayer` in MainActivity), the look switches at once under the still picture, the new screen is recorded, then one diagonal wave from the bottom-left: per 96 px tile a block in the new screen's colour there grows out of the middle (whole steps), then the tile sharpens through 96→48→…→1 px blocks into the new screen. Rising ticks, a thunk at the end; the launcher icon switches only after (`switchLanded`), it makes the system busy. |
| `Nav.kt` | The menu and pages (`Page`: Cartridge (enum `ALBUM`: what's on the camera), Library, Camera, Settings). Menu button and menu on the right by default, left with **Menu on the right** off (`menuRight`), the same in both looks (plain: the drawer flipped with RTL around it). Left: the bar is mirrored (`BarTitle`: title on the right; Settings sub-pages keep back arrow + title on the left). A tap on the menu's empty space below its last item closes it (`closeBelow`), not between items. GB mode: the page slides left with a spring bounce, swish and thunk, a Game Boy style menu behind it (one text size, cursor at the current page), moving in whole grid cells. Plain mode: the standard `ModalNavigationDrawer`, no bounce or sound. |
| `CameraPage.kt`, `LiveCapture.kt`, `GbPicture.kt` | Live View: the camera cart takes pictures clocked by the reader (FlashGBX `PocketCameraCapture`, GPL-3.0): register bank 0x10, threshold matrix per contrast, exposure from the ROM's auto exposure, `CLK_TOGGLE` (0xA9, firmware L16+, boards 5/6/101). Works on the owner's reader (confirmed 0.2.27). Exposure is always the ROM's auto exposure; brightness biases its target, contrast picks the thresholds, like the real camera. Frames go to the library with Take picture; the phone's torch is an optional light. `GbPicture` also has the camera's dither (`fromLuma`) and slot/thumbnail encoding for writing phone pictures later. |
| `PhoneCamera.kt` | Only when Settings → Cartridge → **Phone camera** is on (`phoneCamera`, off by default: the point is the Game Boy Camera). The Camera page's second source: the phone camera (CameraX `ImageAnalysis`, Y plane) turned upright, cropped and averaged to 128 × 112 (`PhoneFrames.luma`, tested), the camera's edge boost (`sharpen`), then `fromLuma`. Feeds the same `liveFrame` / viewfinder / Take picture as Live View (`phoneSource`, `phoneOn`, torch through CameraX while it runs). |
| `ColorCombine.kt` | Colour from grey: three photos through red, green and blue filters → one channel each (4 shades each, up to 64 colours), optional fourth unfiltered photo for the brightness (tested). Used by **Combine colors** (Album / Library selection of 3–4 same-size photos, `CombineDialog`), the phone camera's **Color** mode (each channel through `fromLuma` on its own, from the frame's U/V planes, `PhoneFrames.rgb`) and the cart's Color mode (three guided filter shots, then the same dialog via `combineRequest`). Colour pictures live in the **library as their layers** (`ColorCombine.Layers`: up to 4 grey layers + a strength per channel; `Library` file format v2, v1 still read; `Item.pixels` = the grey version, used for prints and Put on camera). `Photo.color` makes `PhotoRenderer.render` draw in colour, so grid, viewer, save, share and print need nothing special. The viewer's **Colors** reopens the dialog (`Combine.edit`) to swap channels / change strengths (same id, same place) or **Split into photos** (layers not already in the library become grey photos, the colour entry goes). |
| `SaveFx.kt` | Saving to the phone (GB mode, Look & sound → **Saving**, `saveLook`, on by default): a folder slides up from the bottom, a print of the photo (a stack for several, a file for a backup) drops in, the folder bumps, slides away. `vm.playSave(kind, photos)` before the SAVED sound and the message; messages wait for it (`vm.saving`). |
| `CombineFx.kt` | Combine colors / Merge animation (GB mode, `combineLook`: Collide / Stack / Spin in / Off): the shots (tinted by channel) fly out of their tiles and meet, a flash and burst, the result pops and flies off the menu's side to the library. `vm.playCombine`, `vm.combining`. |
| `Merge.kt`, `MergeDialog.kt` | **Merge…** in the selection bar (2+ photos): double exposure (darken / lighten / mix / checker), HDR (mean, Bayer-dithered back to 4 shades), panorama (side by side / stacked), animation (`Merge.gif`, our own GIF89a encoder, LZW tested by decoding with ImageIO in `MergeTest`). `ChipRow` (a sideways-scrolling row instead of a wrapping FlowRow) lives in MergeDialog.kt and is used everywhere chips used to wrap. |
| (Library parts) | `Library` file format v3 adds **parts**: an animation's frames (`frameMs` > 0) or a merge's photos (`frameMs` 0), each with its own size (`CameraSave.Part`, `Photo.parts` / `frames` / `stills` / `merged`). Grid and viewer play animations; the tile shows a 7×7 mark (PlayArrow / HdrOn / Panorama / Layers, picked from the label); Save writes a GIF; Put on cartridge writes the frames (`forCartridge`); **Split into photos** (`splitParts`) adds the parts not already in the library and removes the entry. v1/v2 files still read. |
| `FlyIn.kt` | The **Fly in** load-in effect (last in `LoadEffect`): 8 × 7 pieces per photo arc up from the port (bottom middle) into place, bottom rows first. The tile draws landed pieces; `FlyInOverlay` (root) draws flying ones, from `FlyIn.flights` registered by `LiveThumb`. |
| `GbSpeed.kt` | Phone camera **Speed** (`phoneSpeed`: Game Boy / 2× / Phone) and Color styles (`colorStyle`: Off / At once / Shot by shot / Real filters). Game Boy speed: frame = (32446 + 512 + 16 × exposure steps) M-cycles at 1.048576 MHz (Pan Docs) + `ROM_MS` (an estimate: no measurement of the stock ROM's display time found); exposure steps from the phone's SENSOR_EXPOSURE_TIME × ISO / 100 (Camera2Interop capture callback in `PhoneCameraFeed`), also an estimate. Not checked on a phone yet. |
| `CartService.kt` | Keeps cart jobs going with the screen off: `runOp` starts it (foreground service, type connectedDevice, wake lock, progress notification following `busy` / `progress`) and stops it at the end; if GBCam isn't on screen then, a "done" notification with the result. Always calls `startForeground` before stopping (a job can end before the service starts). `rememberAskNotify` asks for the notification permission once, on the first QuickDump or turning on QuickDump when plugged in. |
| `PrinterLog.kt` | Pictures from Game Boy Printer emulators (a microcontroller on the link cable, e.g. the Arduino Game Boy Printer Emulator), as their USB serial text (115200 baud): raw packets (`88 33`, cmd 1/2/4/0x0F, compression flag, length, data, checksum, 2 reply bytes; data = 2bpp tiles 20 per row, printer RLE; print packet's 3rd byte = palette) or one tile per line. Tested with made-up streams. Library → **From printer…** (`PrinterAdapterDialog`): Listen (`UsbAccess.openSerial`, any usb-serial adapter, prefers one that isn't the GBxCart) or Open a log. Pictures are 160 wide, cut at 256 tall. Not tried with a real emulator yet. |
| `StreamServer.kt` | Camera page **Stream** switch (off by default, stops with the app): the viewfinder (×4, palette or colour) as MJPEG on port 8080 of the phone's Wi-Fi address: `/stream`, `/frame.jpg`, `/` a page. For OBS media/browser source → virtual camera → Discord etc. Keeps the screen on while streaming. Checked on the emulator at 30 fps. |
| `LaunchActivity.kt` | The home-screen icons (activity aliases) point here; it opens `MainActivity` and closes. Switching the icon alias removes the tasks started under the old alias, so `MainActivity` runs in its own task (`taskAffinity` …`.main`, `FLAG_ACTIVITY_NEW_TASK`); sharing the alias's task closed the app when GB mode was toggled (fixed in 0.2.43). |
| `Intro.kt` | Start-up intros, only in GB mode. Motion and timing were measured from captures of the real boot screens: Game Boy (one step per ~2.43 frames, black at once, LCD trail; on a tall phone it falls from the top edge in 80 steps of several pixels), Color (left-to-right reveal, each part yellow → red → magenta → green → blue, fade to white), Advance (small line fades in; letters chain in a beat apart, huge and faint, curl up and over into place shrinking through a rainbow, land with a squash and a slow wobble, harp-like plucked notes climbing a pentatonic (`SoundFx.ladder`, `vm.introLadder`) from the first letter's take-off until the last letter lands (`gbaLettersIn`); the sparkle (wash + glint) starts 250 ms later (`gbaWashAt`) with the "bling" (`SoundFx.bling`), as on the real one: harp while the text flies, bling at the twinkle; magenta wash; glint; fade to white). Drawn as blocks on one grid of screen-pixel cells covering the whole phone; the grid is drawn last over everything. An overlay (not a dialog) so it covers the system bars; fades into the app at the end or on tap. Timed from `introStartedAt` so a rebuilt screen carries on. Original text and chimes only, never the console maker's logo or sounds. Settings has one Intro setting in both modes: Off / On (plain splash) or the styles (GB mode). |

Tests live in `app/src/test/...` (save parsing, frames, protocol framing, LCD preview, media detection, print grid/fill/smooth, updater versions).

## Hardware and format facts

### GBxCart RW
- Needs Lesserkuma's firmware (FlashGBX installs it). The original insideGadgets firmware isn't supported.
- CH340 USB-serial, VID 0x1A86 PID 0x7523, 1 000 000 baud, **no flow control**.
- Reads and writes go in **64-byte transfers** (`MAX_READ` / `MAX_WRITE` in `GbxCart.kt`). This matches FlashGBX's limit for this reader at 1 Mbaud without flow control. See "Open question: read speed" below.
- A missing byte means the data was lost, not that it's late: each 64-byte transfer gets 300 ms, then the line is drained, the address set again and the chunk re-read (up to 4 tries).
- `close()` sends cart power off after every job, so pulling the cart out while GBCam is idle is safe. Don't pull it during a read or write.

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
`CameraCart.readSave` reads all 128 KB (about 5 s, see below), with a progress callback. Order: bank 0 (album list), then the banks holding the album's photos in album order (`firstSlots`), then the rest, so the album is complete early; the busy label then says "Photos are in. Reading deleted photos and the rest…". `onData` gets `isRead(offset)`, not a byte count, because the order isn't by address. Reads start by themselves when a reader appears or is there at launch ("Read when plugged in", on by default); those reads are silent until one chime at the end. Each photo can be opened as soon as its entrance is done; once all are in, the real album (`partial = true`) takes over while the rest reads, with the header laid out identically so nothing moves. Cart actions (delete, recover, undo, Show deleted) wait for the whole save. While a tapped read loads, the app plays a "charge-up": sound and haptics that rise in pitch/strength with progress, and a release hit at the end.

### Album edits: what each action writes

| Action | Writes | Checks first |
|---|---|---|
| Delete (one or selected; "all" is select All → Delete) | album list (74 bytes, both copies) | album list unchanged; each photo's picture unchanged |
| Undo (snackbar after a delete) | the previous album list | album + pictures unchanged |
| Recover | album list with the slot added; if the camera changed, the phone's copy of the photo into a free slot first, then a full re-read | see below |
| Delete forever | that slot's picture + thumbnail overwritten (0xF00 bytes) | album + picture unchanged |
| Erase all save data | everything | optional backup checkbox (off by default) |
| Write .sav | everything, then full verify | |

- The checks exist so GBCam never acts on a stale view: if the cart was taken out and photos were taken or deleted on the Game Boy, the album list or the picture differs and GBCam stops with "The photos on the camera changed since they were read. Read them again, then try once more."
- The picture check covers the one case where the album list comes out identical (last photo deleted, new one taken into the same slot).
- **Put on camera** (`putOnCamera`, from the viewer or a Library selection, confirm says how many deleted photos get written over): checks the album, writes picture + thumbnail (`GbPicture.slotPicture`) plus a copy of the info block of one of the camera's own photos (owner data and its own checksums; the first slot whose block `infoLooksValid`) into free slots (empty first, then deleted ones, `freeSlots`), adds them to the album and reads the whole camera again. Needs at least one camera-taken photo in the save for the info block. **Not yet tried on a real Game Boy.** Own pictures come in through the Library (**Add a picture…**: pinch/drag picks the part (`cameraWindow`), `cameraLuma` shrinks it to 128 × 112, `fromLuma` dithers with brightness/contrast, `ConvertDialog`).
- **Recover from the phone's copy:** if the album or the photo's picture changed, the phone still has the photo from the last read. It's written into a free slot (preferring slots that were empty at the last read, so no other deleted picture is overwritten when it needn't be), added to the camera's current album, and then the whole save is read again because the phone's copy is out of date.
- Deletes don't make backups anymore (the user asked: if you delete it you've already saved it). Erase has an optional backup checkbox.
- **Not yet confirmed on a real Game Boy:** that the Game Boy accepts an album list written by GBCam (the checksum matched a real camera's, so it should), and the free-slot recovery path. If someone reports an odd album on the Game Boy, start there.

### Library bin (0.2.44)
Removing from the library works like a delete on the cartridge: the stamp lands (`removeFromLibrary` → `animateOut`, the same one `explodeThen` uses), the photo is crossed out and goes in the bin (`Library.bin`, `library/bin.txt`: id + time) for the time picked in Settings → Cartridge → **Library bin** (`binHours`: Instant = straight to the explosion, 1 h, 24 h default, 7 days, Never); crossed-out tiles show the hours left, shown with **Show deleted photos** (one toggle for both pages). Undo, Recover (revive) and Delete forever (explosion) as on the cartridge; `Library.load` deletes what's been in the bin long enough. Library photo numbers are their place in the whole library, bin included (`libraryItem` relies on it). Both grids draw tiles through `GridThumb` (animations, shockwave via the shared `centers`). Colour pictures carry a small R-G-B mark; **Put on cartridge** writes a colour picture as its filter shots (`forCartridge`), so a later read can combine them again.

### Reader card and plug-in effects
`ReaderCard`: the reader comes in from below (the card is bumped up); once `cartIn` is true (`CameraCart.onCamera` fires on every passing `checkCamera`; with "Read when plugged in" off, `probeCart` reads just the header) a cartridge (8 × 8 blocks, `CART`; SdCard icon in plain mode) drops in from the card's top, the card bumps down (LAND) and **Read cartridge** turns from muted to the primary colour. No camera cart: "Put the camera cartridge in". The auto-read's bar waits 550 ms (`holdBar`) so the bump shows first. Look & sound → **Plugging in** (`plugLook`, stored by ordinal: new ones at the end, `PlugLook.shown` is the Settings order): Sparkles, Ring, Blink (GB mode, `PlugLight` in `PlugFx.kt`: stars rising from the port / rings of blocks bursting out of it / a power-on blink; each has its own sound; picking one plays it), Bump, Off. The first version's light beam was dropped (the owner found it ugly; its sparkles stayed). Without a reader the card says what's needed and offers Open a backup… and Library. Not watched with a real reader yet.

### Sending photos (`SendFx.kt`)
`vm.playSend` → `SendOverlay`, GB mode only, Look & sound → **Sending photos** (`sendLook`: Full / Short / Bits / Off; Bits = `BitsOverlay`: 8 × 7 pieces fly one by one in a shuffled order). The photo (a copy; QuickDump: the photo itself, its tile hidden) lifts, wraps into an envelope (sides, bottom, V flap, seal; no lower creases: with them it read as the delete cross). Full: up to the top middle, charge (shake, rings, rising ticks), then off. To the library (Keep, Keep all, QuickDump, back out of the bin): arcs out the menu's side at the Library item's height, shrinking in whole cells. To the cartridge (Put on cartridge): jumps, falls into the bottom edge (the USB port) and hops on the cable (**Hops into the cartridge**, `sendHop`; else it shoves) until `runOp`'s `onDone` says the write is done: through on the next landing with a buzz, or springs back out on failure; 1 in 1000 it's stuck 1.6 s first. No room on the cartridge (as of the last read): no write, it flies to the port and is bonked off (squash, burst of blocks, flung off the side; STAMP + ERROR, double buzz), then the message. Unplugging plays the plug effect backwards (`unplugCount`). Messages and Undo offers wait until no send, combine, save or delete animation is playing (`snapshotFlow` in `CamApp`). Put on cartridge from the viewer closes the viewer first. Tile size via `TileSize`, positions via the grids' `centers`. The cartridge path isn't watched with a real reader yet.

### Editing an opened backup
`CartIo` (CameraCart.kt) is what album actions run against: `CameraCart` (the reader) or `FileCart` (the opened `.sav` in memory). `runOp` uses the file while one is open (`fileCart`, set by `openSaveFile`; a read of the real cartridge clears it): no service, no USB; `backupChanged` shows **Save backup**, which writes the file back (`backupUri`, "wt"; else a new file in Download/GBCam) with the save effect. Album edits are enabled by `canEditCart` (reader or backup, not busy, whole save in). Messages say "the backup" (`cartName`). Whole-save reads/writes (Read, rolls, erase, Write save) always go to the reader (`onFile = false`).

### Effect previews, ScrollRow, gridCover (0.2.48)
Each effect row in Look & sound previews on `vm.effectPhoto` (the photo opened last in the viewer, `lastViewed`; else the first on the cartridge or in the library; else a made-up sample): `previewSend` / `previewSave` / `previewCombine`, shot indices from `CameraSave.PREVIEW` (490) down. Opening a backup plays a `LiveRead` with its own effect (`backupEffect`: -1 same as reading, -2 off). `loadFxWait` waits for the effect actually playing so Fly in isn't cut off. Keep peeks the menu open (`menuPeek`, `pageShift`, `libraryRowAt`) and the envelope lands on the Library item. `ScrollRow` (MergeDialog.kt) is every sideways button/chip row: plain mode fades the side with more, GB mode shows a ">" / "<" block. `Modifier.gridCover()` marks bars the screen grid's photo holes must not show through (top bars, the selection bar, snackbars). The selection bar keeps above `mandatorySystemGestures` too: on gesture navigation a sideways swipe there otherwise switches apps.

### 0.2.50
- Every trip to the library tells the same story: `vm.askPeek()` (only with **Land on Library**, `peekMenu`) opens the menu fully (no bounce) and the photo lands on the Library row; used by `SendOverlay` and `CombineOverlay` (Combine and Merge). `playSend` / `playCombine` close it 220 ms after.
- Tile marks (colour, merge/animation) sit bottom-left; bottom-right is the number or the bin's hours.
- Save all names files `Storage.contentName` (stem + hash of the exported pixels) and skips names `Storage.savedNames` already has, so repeats don't copy.
- Backup edits write the `.sav` right after each job (`runOp`'s file branch); `backupChanged` (Save backup) only when that write failed.
- `updateLost`: a different cartridge's last read also leaves its photos as "!" unless they're in the library (deleted ones only for the same camera).
- Camera page: `snapping` drops taps while a shot is stored (quick taps mixed up the filter shots); `rgbShots` moves on before the library write; `brightShot` adds a 4th unfiltered shot; `restartShots`; keeps the screen on while running; volume keys = shutter (`MainActivity.onKeyDown`, `cameraPageOpen`).

### 0.2.51
- Peek: the menu slides in with the page like a drawer (`peeking`: the menu's column is shifted by (1 − slide) × panel), opening only `peekPx` (cursor + icon + measured "Library" + margin; ~a third of the screen with the pixel font); rows slide in over the peek's travel (`rowSlide`). A landing bumps `vm.libraryHit` (`landOnLibrary`, after `playSend` / `playCombine`): the Library row is knocked away from the page in whole cells and springs back, plus 8 blocks puff out (`LibraryHit`: Wiggle / Bounce / Poof / Off, Look & sound → Landing).
- Keep first: `SelectionBar(lead = …)` puts the page's main action before Save; the Cartridge's Keep is a filled button and keeps deleted ones too. The viewer shows Keep (filled) before Save for photos not in the library.
- `Library.rename` (viewer: tap a library photo's name). `ColorCombine.shift` + **Line up** nudges per photo in `CombineDialog` (±8 px, edge pixels fill).
- Merge editing: `vm.editMerge` reopens `MergeDialog` on an entry's parts (`mergeEditing`); Keep replaces it (same id and date; animations: new entry, old removed). The dialog's photo row reorders / drops photos (2 stay). All-colour selections merge per channel (`resultColor`, kept as `Layers`).
- Phone camera **Unprocessed** (`phoneRaw`): Camera2 NOISE_REDUCTION / EDGE / HOT_PIXEL off, tone map gamma 2.2. Front camera **Screen light** (`screenLight`): `snapLive` shows a white full-screen dialog at brightness 1 for 600 ms, then takes the frame.

### 0.2.52
- Settings pages: Look, Sound & feel, Effects (was one Look & sound), every page in `Group(title) { }` boxes (GB: outlined pixel box; plain: tonal container). Effects shows only Plugging in outside GB mode.
- `SaveStyle` (Folder / Phone / Drop / Off, pref `saveStyle`; old `saveLook` bool migrates): `Saving.style`, drawn in `SaveOverlay`.
- Library: `groupByDay` (local day of `savedAt`), a full-span header per day with Save (`askSaveAll` of that day) and Select.
- Printing: darkness gammas pulled in to 1.6 / 1.4 / 1.25 / 1.1 / 0.95 after QL test prints (1.9 lost the light grey, 0.8 merged dark grey and black). Preview through `PrintJobs.thermalLook` with a `ThermalProfile` per printer model (QL measured; Epson / PT copies until their prints are photographed). **Calibrate** (`printCalibration`): `PrintJobs.calibration` stacks `calibrationRow(1..5)` each laid out at its own darkness (along the tape on a PT); rows are curve scales (`CALIBRATE_FIRST` = the five steps ÷ the middle one); picking a row stores it per printer (`printScale:<printer id>:<media id>`, multiplies the darkness curve, darkness back to 3); All too light / dark prints `calibrateNext`. `PrintJobs.job` is the one place jobs are made.
- `CartFrames`: the camera ROM's 18 frames (banks 0x34–0x35, community layout, not checked on hardware), read by the first cartridge read (`readCamera` → `fetchCartFrames`, quiet) or on request (`readCartFrames`; the frame row's **Cartridge frames…** tile, `cart = -1`, while none are kept), kept in `filesDir/cartframes.bin` only (never in the repo or APK), `FrameMode.CART` + `cartFrame`, rendered in the palette (`cartFrameBitmap`). A frame whose map points past its 96 tiles is skipped, so a wrong layout shows fewer frames rather than garbage.
- Unprocessed adds SHADING_MODE_OFF and a linear TONEMAP_CURVE.

### 0.2.55
- The strip starts with `calibrationGuide()` (black text, `CALIBRATE_GUIDE`, 160 × `GUIDE_H`).
- Calibrate moved to the printers list (`PrinterCalibrate`, under each saved printer; Settings → Printers opens it), out of the print dialog: one place.
- Combine **Line up**: pick a photo (chips), drag the preview to move it in whole pixels (±16); **Auto** = `ColorCombine.bestShift` (correlation, so brighter filter shots still match) of each photo against the green one.
- Camera page: the shot blocks sit on the viewfinder's top-left corner (`ShotBlocks`).
- Every area and setting name is `titleSmall` (bold in GB mode): Settings group headers, chip-row names, `GroupLabel`.

### 0.2.57
- **Seeing animations without a phone:** `sh tools/frames.sh <scene>…` draws scenes (`tools/Frames.kt`) as frame sheets. Look at the frames after changing any effect; `…Wide` = phone on its side.
- Landing on Library: the target is the Library icon's own live position (`vm.libraryIcon`, `libraryAt()`), on either side and past a camera cut-out. With the menu on the left a peek doesn't shift the panel.
- `libraryPage(on)`: switching to the Library mid-send ends the menu trip; the photos then arrive on the page (`ArrivalOverlay`: fly in sealed, land, unwrap; one loop, cues from `arriveCue`). A combine on the Library page (`stays`) lands its result on its own tile (`landing { save }`).
- `CombineFx`: overlapping shots show their real mix (`CombineMix`; LIGHT = light adding up on black). Panorama pieces keep their shape and use `Merge.places`.
- `SaveFx` folder: back, photo, front, in that order, so photos fall in between; up to 3.
- Panorama: `Merge.Join` (overlap, slip) per seam; `bestJoin` finds it (correlation, at least 0.6, else side by side); the overlap is an ordered-dither fade, the same dots in every channel. Joins aren't stored: Edit matches again.
- Merge dialog: Edit opens as what it was (`Merge.modeOf`), Add… puts in library or cartridge photos, a name you gave stays.
- Colour in merges and animations: parts keep their colour layers (library format 4), `ColorCombine.perChannel` mixes grey and colour. `Library.MAX_SIDE` was 256, so panoramas of 3+ photos vanished from the library until now (the files were still there).
- `PrintSpeed` per printer (pref `printSpeed:<id>`), sent with each job only: Epson `GS ( K` fn 50 (1 slow, 9 fast) and a reset after; the QL's quality bit in `ESC i z`. Each speed has its own calibration. Not tried on the Epson yet.
- Calibrate shows drawn boxes (`ShadeBoxes`): good, too light, too dark.

### 0.2.58
- `SplitOverlay` (CombineFx.kt): splitting is Combine backwards. `splitInto` gets every photo (also ones already in the library, never ones in the bin) and they fly from the old tile (`vm.tileAt`) to their own.
- `EraseLook` (EraseFx.kt): Explode / Wipe / Off for Erase everything; `WipeOverlay` covers the tiles until the save is swapped. Settings previews it on `ERASE_PREVIEW`.
- Writing a backup to the cartridge plays `playSend(toCart)` with its first photos for as long as the write takes.
- **Several photos at once** travel in one `Bundle` (BundleFx.kt): envelope (up to 10), package (up to 20), tall cardboard mailer (more; the owner found a sack odd). `Scoop` (standard): it swoops up from below, mouth up, and takes them in. `Gulp`: it hangs at the top, mouth down, and they hop in; also used when the photos aren't on screen (a backup). On the Library page it turns over, is shaken and they fall onto their spots (`drawUnpacking`). One photo is still wrapped by itself. At most 9 photos are drawn (`HOPPING`), whatever the count; splitting and merging draw 8 (`MANY`). Draw shapes in a few big rects, never cell by cell.
- **Put on cartridge** goes into the port (bottom edge) with a reader; into an opened backup it lands on **Cartridge** in the menu (`Sending.toFile`, `vm.landPage`).
- The envelope is drawn like a real one: back and flap, what's in it, then a front that dips in a V between the side folds, so the photos show (`peek`, `fan`). Its flap turns over the top edge in `BundleTime.SHUT`: inside colour while it stands, paper colour once it's over the front, then a sticker.
- `Bundle.stuffed(count)` (0..1) is how crammed one is: sides, lid and bottom bow out, corners sticking out, more tape (both envelopes fold with the same `flap`; tipping one over shows its other side, `front` = the address side, never the same side upside down; no crease lines or spikes: they looked odd); it strains before it flies and slims down as photos fall out. `sh tools/frames.sh stuffed` draws them all.
- **Every animation has its own case.** `sh tools/frames.sh actions` in tools/Frames.kt runs each action on an opened backup and writes down what played, what it said and what ended up in the file. Put back and Recover return on their new spots, only once written (`revive`); Remove (overwritten) stamps; Save original uses the folder; Photo! rolls fly to the Library. Erase leaves an opened backup alone; Restore closes it (unless it has unsaved changes) and shows the cartridge; a backup's photos never count as overwritten.
- **Printing** (`PrintOverlay`, PrintFx.kt; Settings → Effects → Printing, `printLook`): once the printer has the job, a small printer feeds the photos out (up to 3). Off = just the sound.
- **Switching pages** (PageFx.kt, `pageLook`: Slide / Wipe / Iris / Off): `vm.turnPage(change)` always makes the change, once, whatever interrupts it (`PageTurn.swap`). Picked in the menu, Slide is the menu's own (`GbNav`, `pageSwap`): the page beside it is pushed off the edge and the new one comes in; Wipe and Iris shut the menu at once under a picture of the old page (`menuShut`). Never both at the same time. The page survives a recreate (`rememberSaveable`).
- **Taking a picture** (ShotFx.kt, `shotLook`): the print flies from the viewfinder into the MENU button (`menuButton`, knocked by `menuHit`); a list, so shots in quick succession overlap. Add a picture… uses it too (from `convertAt`).
- **The rest** (MoreFx.kt, one switch, `extraFx`): sharing (an envelope, off the top; not from an open photo, which covers it), Photo! rolls (film strip), Show deleted (`turnsUp`), palette / frame changes in the viewer (`WipedOff`), pictures from a printer (`PaperFeed`), the camera screen coming on. An update fills a cartridge (`FillingCart`).
- The viewer grows out of its tile and goes back into it (`growPhotos`): scaled evenly so the photo covers the tile, the card unfolding around it. Close it with `onDismiss()` inside `PhotoDialog`.
- The shutter closes and opens on the viewfinder (GB mode); plain mode keeps the white flash.
- **Picked photos stay picked** until a pop-up really did something (`vm.pickDone++`); Cancel keeps them. Pop-ups you edit in don't close on a tap outside.
- **Phone on its side**: pictures in pop-ups use `Modifier.pictureSize(ratio)`, so the controls stay in view.
- The Tracker page is gone (owner's call); it's in the git history up to 0.2.57.
- **Screen look**: Off / Game Boy / CRT (`LcdSpec.crt`, `CrtRenderer`: beam lines, stripes, glow, in linear light). Prints never use CRT.

### Overwritten photos
`updateLost` runs when a full read lands: photos of the previous read (active or deleted) whose pictures are nowhere in the new save of the same camera (same Game Face, or some pictures shared) become `lost` (index `LOST_BASE` 500+, slot -1), shown after the album with a "!" for `lostReads` reads (pref; -1 = until closed, 0 = off), dropped once they're on the camera again (`lost` filters by `cartHashes`). Tiles can be held/selected like the rest (Keep, **Put back** with the revive heal first (`vm.putBack`), Remove = `forgetLost`); the viewer has Keep and Put back. Holding photos no longer needs the reader (`canPick`); the cartridge-only actions check `canEditCart`. In memory only.

### Sounds
`vm.sounds` = GB mode + Sounds + `audible()`: never with the screen off or locked (keyguard), on silent/vibrate only with **Sounds in silent mode** (`soundsInSilent`). Every sound has its own AudioTrack, so they mix; **Game Boy channels** (`gbChannels`, off by default) gives each `Sfx` its Game Boy channel (`SoundFx.channelOf`: pulse 1, pulse 2, wave, noise) and a new sound stops the one playing on its channel; the boot chimes are exempt. Auto-reads play the load-in sounds when GBCam is on screen (`CartService.onScreen`), silent otherwise.

### Tile marks
A cartridge photo that's also in the library (same pixels, not in the bin) shows the Library icon top-right; a library photo that's on the cartridge shows the Cartridge icon (`libraryHashes` / `cartHashes`).

### Save all
`askSaveAll` → `SaveAllDialog`: swipe through every photo rendered exactly as Save writes it (`exportBitmap`, shown 1:1 when it fits), size and look in one line; **Change look** opens the viewer.

### Screen grid cut-outs
`noGrid` / `screenGrid` match by the window's layout root (`findRootCoordinates`), not `LocalView`: a dialog's LocalView can be the main screen's, which cut the main screen's photos out of every pop-up's grid (fixed in 0.2.45).

### QuickDump (UI: "Move all to the library", "Move all when plugged in")
`quickDump()` (menu; or instead of the auto-read with "QuickDump when plugged in", pref `autoDump`; keeps going with the screen off through `CartService`) = a normal read, then every active photo into the library, and only once they're all there the album is emptied (`albumWithout`, stamp animation, Undo offered). Pictures stay in their slots until the camera takes new ones. Not yet tried on the real reader.

### Album UI
- Album and Library work the same (`PhotoGrid.kt`). Long-press a photo to start selecting; taps add/remove; All / Cancel. The bar is the page's Scaffold `bottomBar` (pinned, buttons scroll sideways); it clears after an action (`vm.selectionDone`). The viewer has Delete for cartridge photos; Print from the viewer closes it. GB mode turns off the overscroll stretch (`LocalOverscrollFactory`), which pulled photos out from under the screen grid. Selected photos get a ring and tick badge in the theme colours (`CheckMark`: the 7×7 pixel tick in GB mode). Messages use `AppSnackbar` (square, pixel ✕ in GB mode). The bar offers Save, Share, Print, and Recover (for deleted ones) / Delete (for the rest). Back or Cancel leaves selection.
- Animations (in `CamScreen.kt`, timing constants `EXPLODE_MS`, `REVIVE_MS` in `CamViewModel.kt`):
  - **Stamp** (normal delete): a pixel X (drawn on the photo's own pixel grid, `pixelX`) drops in from above and slams onto the photo at 35 % of the animation, the photo jolts and darkens, then drops away. With "Show deleted photos" on it stays crossed out in place instead. Deleted photos are darkened (`DELETED_DIM`); GB mode adds the pixel X, plain mode a small trash badge.
  - **Explosion** (delete forever, erase): shake, flash, fade, palette-coloured shards in whole photo pixels.
  - **No scaling or rotating pixel art in GB mode** (the owner hates mixels). Every load-in effect frame draws from ×3 `evenPixels` pictures with Low filtering (`x3()` source rects), never the raw 128×112 with FilterQuality.None: animations move, fade and flash, shards and sparkles snap to the photo's pixel grid, picked photos don't shrink in GB mode, Pop blinks instead of springing.
  - **Shockwave** (both): starts at the impact frame, travels at `WAVE_SPEED_DP`; each photo is flung away from the hit when the wave reaches it (closer = sooner and harder) and springs back with a damped wobble.
  - **Revive** (recover/undo): the photo lifts off with a shadow, bobs while a light beam and sparkles heal it, then settles.
- Photo viewer: pinch / double-tap zoom, swipe; a pinned ✕ at the top right; groups Picture (palette and frame fold out as sideways rows, the frame row with this photo in every frame and saved border; Edit border on this photo), Size (one sideways row of ×N; the line under the buttons shows the real pixel size and folder) and Game Boy screen. Without GB mode, palette, frame and size are ordinary drop-down menus (`MenuChip`). While a photo plays in, the frame and screen look are drawn around it from the start (a blank-photo export plus `DotGaps`); Print, Save, Share, and Recover / Delete forever for deleted photos. The Palettes & frames settings page only keeps what the viewer doesn't have (palette colour editing, your own frame image).

### Printing
- Pipeline in `PrintJobs.kt`: the photo is rendered, scaled to whole dots per pixel, then ordered-dithered (Bayer). Darkness is a gamma step (`DARKNESS_GAMMA`).
- **Fill width:** doesn't stretch (stretching made uneven "mixels"). It trims up to 16 border pixels so each pixel gets one more whole dot (for example 5 dots per pixel → 139 pixels wide on 62 mm).
- **Print grid** (opt-in, off in Smooth): a dotted line between pixels (every other dot), with a tone boost so the print isn't washed out. Only offered when there are at least 4 dots per pixel.
- **Smooth prints:** prints the Game Boy screen look at scale 5 with fine dithering. Edge shade is always off for prints (it greyed the border, which shrank the picture and broke the white-side crop). Near-white becomes clean white (`cleanWhites`), and with Fill width the white sides are cropped (`cropWhiteSides`).
- Darkness, Smooth, Fill width and Grid live only in the print dialog (next to the preview); Settings → Printers only opens printer setup.
- The print dialog detects the loaded roll (SNMP or USB status), shows a preview with zoom, and opens printer setup when no printer is set up yet.

## Tested on real hardware vs not

Tested: reading, saving, sharing, deleting on the reader, printing on a QL-710W over Wi-Fi (plain, grid, fill, Smooth), SNMP roll detection, self-update, sounds.

Not yet tested on real hardware: the Game Boy accepting GBCam's album edits, recover / delete forever / free-slot recovery on a real cart, haptics feel, zoom gestures, USB status detection on a QL, the PT-E550W and its detection, die-cut label names.

## Backlog

- **Other readers** (from FlashGBX's drivers, not tried on hardware): GBFlash (CH340 like the GBxCart, or CDC 16C0:27DD) and Joey Jr (0483:5740, Lesserkuma's LK firmware) speak the same commands at 2 Mbaud. `GbxCart.open(kind)`: a CH340 reader that fails at 1 Mbaud is retried at 2 Mbaud; the Joey Jr gets `55 AA` (reply contains "Joey"), then `LK`, and `KL` on close. Live View stays GBxCart-only (`CLK_BOARDS`). 
- **GB Operator (Epilogue):** not supported. Its USB protocol isn't published; only partial community notes exist (jaames/gb-operator-reverse-engineering: VID 7504 / PID 24600, bulk IN/OUT). Needs someone with one to record its traffic. Sanni's cart reader works stand-alone (SD card): its `.sav` files open with **Open a backup…**.
- **Later (owner's idea): your own sounds.** Make your own sound effects and music in the app (a small loop maker, the Tracker, was in until 0.2.57: see `Tracker.kt` in the git history) and optionally use them as the app's sounds; and hook into the Game Boy Camera's own music maker (Trippy-H, under Play). First find out whether Trippy-H keeps its songs in the cartridge save, and where.
- **Later (owner's idea): LSDj.** The Tracker page (removed in 0.2.58) was a first try and didn't suit it. Through the cart reader: list, export, import, delete and manage LSDj songs in the save, render them to audio, maybe edit. The save format is documented by open tools (liblsdj, lsdpatch): read those first. Editing is the biggest part. Needs the reader to accept non-camera carts (`checkCamera` wants type 0xFC today).
- Ideas the owner raised (not started): reader firmware updates (risky: a failed flash can leave the reader needing a desktop to recover).

- **Photo! rolls** (`CameraCart.readRolls`, Settings → Cartridge → "Photo! rolls to the library"): gb-photo stores 7 rolls in the 1 MB flash ROM; roll n = a byte-for-byte copy of the 128 KB save at ROM 0x20000 × (n+1) (`slot_to_sector` = ((slot+1)<<3) + (ofs<<2) in 16 KB banks), read with the bank register at 0x2100 and the 0x4000 window; a roll counts only if its album block is valid (`CameraSave.validAlbumBlock`). New photos go to the library as "Roll n". Read-only; not tried on a Photo! cart yet.
- **Other camera boards** (checked from their docs, not on hardware): HDR's Gameboy-Camera-Flashcart, the PCBWay Game Boy Mini Camera and Boichot's Mini Flashable Camera all use a real MAC-GBD with FRAM, so through a GBxCart they look like a stock camera; `checkCamera` only tests cart type 0xFC (not the title), so other camera ROMs (Hello Kitty, Photo!) should pass. Gaps: dual-ROM boards show whichever ROM the switch selects.
- **Bluetooth printing (parked by the owner: only after the current feature list is built and on their phone):** Action / Crafts&Co mini printer = LuckPrinter family (service ff00, write ff02, notify ff01/ff03 credit flow, `10 FF F1 03` start, ESC/POS raster `1D 76 30`, 384 dots; MIT reference ChiaraCannolee/thermal-pocket-printer-basic); cat printers (AE30/AE01, `51 78 … CRC8 FF` frames; rbaron/catprinter MIT). 384 dots = 3× a 128-pixel photo.
- **Printer-emulator adapters:** the Arduino-style serial text is done (`PrinterLog.kt`). The RP2040 pico-gb-printer is a USB Ethernet device with a web page, not serial: not supported.

- **Load-in effects** and **fast reads** shipped in 0.2.21 but the effects haven't been watched on the phone yet: ask how they look and sound.
- README is user-facing; keep it in sync when features change.

## Read speed: what was tried (settled, v0.2.21)

- Reads use **512-byte transfers** (`FAST_READ` in `GbxCart.kt`), still with the address set again for every 512-byte piece (`CameraCart.readSave`). Writes stay at 64.
- Measured on the real reader: 64-byte reads 5.3 s, 512-byte reads 4.7–5.3 s, **identical CRC32** of the whole save. The gain is small because the reader itself only pulls about 46 KB/s off the cart; ~3 s is the floor whatever the chunk size. Don't promise "2 s" again.
- **Reading a whole 8 KB bank in one request (address set only once) returned wrong data** on the real reader (different checksums). Don't do it.
- Fallback: a chunk with no reply gets one more try at 512, then the rest of that read uses 64. Every full read starts at 512 again. "Fast reading" in Cartridge settings turns it off.
- Debug knobs: `adb logcat -s GBCamUsb` shows "Read N bytes in X ms … CRC32" after every full read. `adb shell setprop log.tag.GBCamSlowReads DEBUG` forces 64-byte reads (set back to INFO after). `setprop log.tag.GBCamUsb DEBUG` turns on a byte-by-byte trace that slows reads a lot; leave it at INFO normally.
- Unexplained: once during testing the save's checksum changed between reads without the cart being touched, then stayed stable. GBCam doesn't write during a read. If it happens again, keep copies of the reads and diff them.

## Load-in effects (v0.2.21)

While reading, `CameraCart.readSave(progress, onData)` hands the partial buffer to the view model. As soon as the album list is in, the grid shows the right number of empty slots (`CamViewModel.live`), and each photo appears once its slot's picture has arrived, with the effect picked in Settings → Look & sound ("Photos appear while reading"): **Pixels** (tiles laid down in data order with a cursor, rising ticks), **Tetris** (rows fall and stack bottom-first, a thunk per row), **Shuffle** (scattered tiles slide home, a swish), **Pop** (a white flash and two blinks with the shades swapped), **Printer**, **Mosaic**, **Dissolve**, **Fade**, **Scanline**, **Spiral**, **Blinds**, plus **Random per photo** / **Random per read** (`effectFor(index)`, seeded by `readSeed`). Outside GB mode it's always a plain fade (`SMOOTH`). New entries go at the end of `LoadEffect`: the pref stores the ordinal. Each photo ends with a POP sound/haptic; with an effect on, the progress charge-up is muted and the effect sounds replace it. The real album replaces the live one `LOAD_FX_MS` after the read ends. Not yet watched on the phone at the time of writing.
