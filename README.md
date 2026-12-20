# GBCam Manager

Get your Game Boy Camera photos onto an Android phone over USB, using a **GBxCart RW** cart reader. (Called CamDump until version 0.2.24; photos saved back then stay in `Pictures/CamDump` and `Download/CamDump`, new ones go to the `GBCam` folders.)

It does what the GB Camera tools in [FlashGBX](https://github.com/Lesserkuma/FlashGBX) do, on your phone:

- Read all 30 album photos, plus the Game Face and Last Seen Image
- Show or hide photos marked as deleted
- **Reads by itself** when the reader is plugged in with a camera in it, or is there when GBCam opens (Settings → Cartridge). Photos can be opened as soon as each one is in
- Photo viewer: pinch to zoom, swipe to the next photo, and grouped controls for the palette, frame, save size (×1 to ×10, with the size in pixels shown) and screen look
- Color palettes: Grayscale, Original Game Boy, Pocket, Light, Super Game Boy, the Game Boy Color palettes, palettes by pixel artists, and your own: edit any palette's colors and save it as one of yours
- Save at 1×–10× with sharp pixels (nearest-neighbour), with or without a frame:
  - the FlashGBX frame
  - **My border**: make your own, with a border color, a pattern (dots, stripes, checker, grid), a line around the photo, and pixel text above and below, with symbols (♥ ♡ ★ ♪ ♫ ♦ ♠ ♣ ☺ ☠ ☕ ✿ 💡 🔒 🐟 € § ¿ and more). It uses the palette's colors, so it changes with the palette. Save as many borders as you like and switch between them, also from the photo viewer
  - your own frame picture, any size: it is fitted around the photo at 160×144 (the photo itself stays 128×112). If the picture is see-through in the middle, the photo goes underneath, so the frame's art can overlap its edges
- Save one photo or all of them to `Pictures/GBCam`, or share one or all of them. **Save original** keeps the untouched 128 × 112 picture (the camera's own four greys, no palette, frame or scaling) in `Pictures/GBCam/Originals`
- **Library**: keep photos on the phone (Keep in the photo viewer, or "Keep all in the library" in the menu). They stay after the camera is erased and still take any palette, frame and size. **Move all to the library** (menu, or by itself with "Move all when plugged in") reads the camera, keeps every photo here and frees the camera's album in one go, so you can get straight back to shooting. It keeps going with the screen off and tells you when it's done. Hold a photo to select several and save, share, print or remove them together (the buttons stay at the bottom while you select). **Add a picture…** turns any phone picture into a Game Boy Camera photo (128 × 112, four shades, the camera's own dithering, with brightness and contrast; **Color** keeps its colours as filter layers), and **Put on cartridge** writes library photos into free spots of the camera's album, so the Game Boy shows them like its own. Removing one crosses it out and keeps it in the bin for 24 hours (Undo, Recover or Delete forever, with Show deleted photos; Settings → Cartridge → Library bin picks Instant, 1 h, 24 h, 7 days or Never), like a delete on the cartridge. A colour picture goes on the cartridge as its filter shots.
- **Settings** has **Look**, **Sound & feel** and **Effects** pages, each in short groups. The Library groups photos by day, each day with **Save** (that day to the phone) and **Select**. **Cartridge frames**: the first time you read your cartridge, GBCam also reads the 18 frames built into its ROM (about a second; kept on your phone only, never shipped with GBCam). They show up in the viewer's frame row like any frame. Not read yet? Tap **Cartridge frames…** in that row with the reader plugged in, or Settings → Cartridge → **Get the cartridge's frames**. Not tried on a real cartridge yet.
- **Printing**: the preview shows what thermal paper does (dots spread, dark areas go blotchy, the ink is a deep grey). Settings → Printers → **Calibrate** (under each printer) prints every darkness step as a row, with a short guide on top; tap the number of the row that shows all four shades best, or **All too light** / **All too dark** for one more strip further that way. Each printer keeps its own for each paper or tape; Calibrate again any time.
- **Effects** (GB mode): **Sending photos** plays a little animation when photos go between the cartridge and the library (Full, Short or Off): the photo wraps into an envelope and flies to the library, or hops into the cartridge until the write is done. **Plugging in**: sparkles from the port, a ring, a blink, a bump, or nothing. **Bits** sends the photo piece by piece instead. With no room left on the cartridge, the photo gets bonked off the port. **Combining colors**: the shots fly out of their spots and collide, stack or spin into one. **Saving**: what you save drops into a folder, onto a phone's screen, or into the bottom edge (Folder, Phone, Drop, Off). Pulling the reader out plays the plug-in effect backwards. **Fly in** (Photos appear while reading): each photo's pieces arc up from the bottom into place. **Opening a backup** has its own effect (the same as reading, Off, or any other). Each effect setting shows a preview on the photo you opened last, so you can pick without a reader. Anything going to the Library (Keep, Combine, Merge) slides the menu open just enough to show **Library** and lands on it; **Landing** picks how Library takes the hit (Wiggle, Bounce, Poof or Off), and turning **Land on Library** off has it fly out the side instead. Off the cartridge, **Keep** comes first in the viewer and the selection bar; tap a library photo's name in the viewer to rename it. Photos already kept (or already on the cartridge) carry a small mark. **Save all** shows each photo as it will be saved first, and skips pictures already saved the same way, so pressing it twice doesn't make copies.
- **Camera (Live View)**: see what the Game Boy Camera sees, live, through the reader with no Game Boy, with the camera's own brightness, contrast and sharpening, and keep the pictures you like in the library. The phone's flashlight can light up the scene. Needs a GBxCart RW v1.4 or newer (or a Mini) with firmware L16 or newer. New and not tried on many readers yet
- **GB mode** (Settings → Look & sound, off by default): the whole app in the four colors of the palette you picked (dark in dark mode), with a pixel font, square corners and pixel-style controls, GBCam's own chiptune sounds (filtered the way the Game Boy's own sound circuit does it; they can be muted on their own; they stay quiet with the screen locked and, unless **Sounds in silent mode** is on, with the phone on silent or vibrate; **Game Boy channels** lets only one sound play per channel, like the real sound chip, so a new one cuts the last one off) a start-up intro, pixel icons and an optional screen grid over the app (on by default; photos stay clean). The home-screen icon switches to a pixel version too. Without it GBCam is a plain app that still takes its accent colors from the palette, with a short splash you can turn off and an ordinary progress bar while it works with the cartridge
- **Game Boy screen**: saved photos look like the original Game Boy's reflective screen: the dot grid, ink bleeding into the gaps, a soft shadow under dark pixels (none, soft or strong), the fine grain of the reflector and a little shade at the edges. Saves at 6× or more so the grid shows
- **Print** to a Brother QL-710W (DK rolls and labels), a Brother PT-E550W (TZe tape) or an Epson TM-T70II receipt printer, over Wi-Fi or plugged in by USB (also through a hub, next to the GBxCart). Photos print in dot patterns like the Game Boy Printer, with a preview first. Printers on the Wi-Fi are found automatically and remembered by name, so they keep working when their IP address changes
- **Start-up intro** (in GB mode) in the style of the Game Boy, Color (the default) or Advance boot screen, timed from captures of the real ones and filling the whole screen like a pixel grid, with your own name and an optional second line. The Game Boy one can use your palette, and all three have a dark version. Tap to skip
- **Overwritten photos**: if the Game Boy took new photos over ones GBCam read before (deleted ones too), the next read still shows them at the end with a **!**, so you can keep them or put them back (hold to select several; Settings → Cartridge: Off, 1 read, 3 reads or until GBCam closes; only kept while it's open). Without the reader you can still hold photos to save, share, print or keep them
- **Delete all photos** on the camera: hold a photo, tap All, then Delete (frees the slots and keeps your Game Face and settings)
- **Erase all save data**, the same as FlashGBX's "Erase cartridge save data"
- Save a `.sav` backup, open a `.sav` file without the reader, or write a `.sav` back to the camera

Before any change, GBCam checks that the photos on the camera are still the ones on screen. Deleting only takes photos out of the album, like the camera does, so you can Undo it or recover them later. Erasing can save a full backup to `Download/GBCam` first. Writes are read back and checked.

## What you need

- A GBxCart RW v1.4 or v1.4a/b/c running Lesserkuma's firmware. FlashGBX installs it the first time you connect the reader on a computer and accept the firmware update. The original insideGadgets firmware isn't supported. A **GBFlash** or a **Joey Jr** with Lesserkuma's firmware should work too (they speak the same commands), but haven't been tried yet; Live View is GBxCart-only.
- An Android 10+ phone with USB OTG, and a USB OTG cable or adapter
- A Game Boy Camera (Pocket Camera) cartridge

## Use

1. Plug the GBxCart RW into the phone with the camera inserted.
2. Open GBCam and tap **Read cartridge**. Allow USB access when Android asks. The album's photos come off first; after that GBCam reads the rest of the save (deleted photos and empty slots) for Show deleted, Recover and backups.
3. Choose a palette, a scale and a frame, then **Save all**, or tap a photo to save or share it.

The menu (☰, or MENU in GB mode, where the page slides away to show it; on the right, or the left with Settings → Look & sound → Menu on the right off) goes to the Cartridge (what's on the camera), the Library, the Camera, the Tracker and Settings, and has **Open a backup…** / **Back up cartridge** (`.sav` files; an opened backup can be edited like the cartridge, and each edit is written to the file straight away; if the file can't be written, **Save backup** saves a copy) and **Print all photos…**. Erasing and restoring a backup are in Settings → Cartridge, printers under Settings → Printers. To delete every photo, hold one, tap All, then Delete. To print one photo, tap it and choose **Print**.

Printing over USB: read the photos first, then plug the printer in instead of the reader, or use a USB hub for both. If a Brother QL shows up as a drive, turn off its Editor Lite mode.

## Build

```
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.

`tools/check_print_jobs.py` compares GBCam's Brother print jobs with the brother_ql and ptouch Python libraries (instructions inside). `tools/make_pixel_font.py` rebuilds the pixel font from `PixelFont.kt`.

## Not affiliated with Nintendo

GBCam Manager is a free fan-made tool. It isn't affiliated with, endorsed by or sponsored by Nintendo. Game Boy and Game Boy Camera are trademarks of Nintendo, used here only to say what the app works with.

## As a camera on your computer

Turn on **Stream** on the Camera page and open the address it shows on a computer on the same Wi-Fi. In OBS, add it as a media or browser source and start the virtual camera to use it in Discord, Zoom and the like.

## Photo! rolls

If your camera runs **Photo!** on a flash cart, its extra rolls (up to 7 × 30 photos) can be copied to the Library: Settings → Cartridge → **Photo! rolls to the library**. Nothing on the cart changes.

## Tracker

Make little chiptune loops with GBCam's own sound chip: two pulse channels and noise, 16 steps. Tap squares to place notes, set the tempo, play it as a loop and share it as a WAV.

## From a printer emulator

If you have a Game Boy Printer emulator (a microcontroller the Game Boy prints to over the link cable, like the Arduino Game Boy Printer Emulator), plug it into the phone and tap **Library → From printer… → Listen**, then print from the Game Boy. Logs saved from one open there too.

## Colour

Take the same view three times through **red, green and blue** filters (gels or sheets in front of the lens), select the three photos and tap **Combine colors** for one colour picture with up to 64 colours. It goes into the Library with what it's made of: open it and tap **Colors** to change which photo is which colour, how strong each is, line them up if the camera moved between shots (**Line up**: **Auto**, or pick a photo and drag the picture), or split it back into photos. A fourth photo without a filter can give the brightness. On the Camera page, **Color** does this for you: with the camera cart as three guided shots; with the phone camera **At once** (one shot), **Shot by shot** (three shots, the viewfinder showing each filter's view) or **Real filters** (three guided shots through your own gels). Coloured blocks in the viewfinder's corner show which shot is next; **Start over** begins again at red, and **Brightness shot** adds a fourth shot without a filter. The volume keys take a picture, and the screen stays on while the camera runs.

**Merge…** (select 2 or more photos): **Double exposure** (darken, lighten, mix or checker), **HDR** (the same shot at different exposures, averaged and dithered back to four shades), **Panorama** (side by side or stacked) and **Animation** (a looping GIF to share or save, with your border and screen look). Move photos left or right in the row to change the order, or ✕ one to leave it out. Colour pictures merge in colour. Kept in the library, merges and animations carry a small mark (animations play in the grid and the viewer); **Edit** reopens Merge on what it's made of, and **Split into photos** turns it back into the photos it was made from. Opening something that isn't a backup says so.

## Camera page

Live View through the cart reader, or (turn it on in Settings → Cartridge) the **phone camera** with the Game Boy Camera's limits (128 × 112, four shades, its dithering and edge boost). Same brightness, contrast and sharpen controls; pictures go to the Library. The phone camera's **Speed**: **Game Boy** runs as fast as the real camera would in that light (it slows down in the dark, from the camera's own timing; the exposure is estimated from the phone's), **2×**, or **Phone** (as fast as it goes). **Unprocessed** asks the phone to skip its own noise reduction, sharpening, lens-shading fix and tone curve (light in = level out), for a picture closer to the bare sensor. With the front camera, **Screen light** turns the screen white at full brightness while a shot is taken. **Add a picture…** in the Library turns any picture into a camera photo: pinch and drag to pick the part, set brightness and contrast.

## Credits and license

The USB protocol, save layout, palettes, erase pattern and the FlashGBX photo frame (`app/src/main/assets/flashgbx_frame.png`) come from [FlashGBX](https://github.com/Lesserkuma/FlashGBX) by Lesserkuma. That makes this a derived work, so it is licensed under GPL-3.0 like FlashGBX (see `LICENSE`). USB serial uses [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT).

The Brother print jobs follow [brother_ql](https://github.com/pklaus/brother_ql) (GPL-3.0; the DK label table comes from it) and [ptouch](https://pypi.org/project/ptouch/) (LGPL-2.1+; the TZe pin table comes from it). The Game Boy screen look is GBCam's own code; its method follows Harlequin's Game Boy shader for libretro, and the grain size and strength follow the measurements published for the Brick Boy emulator. The sound effects are made from scratch.

Game Boy and Game Boy Camera are trademarks of Nintendo. This project is not affiliated with Nintendo, insideGadgets or Lesserkuma.
