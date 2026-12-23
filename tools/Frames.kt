package dev.vibribbonee.camdump
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import android.graphics.*
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
/**
 * Draws the app without a phone: each function here is a scene that ends in a picture (frames next to each other).
 * Run with tools/frames.sh; not part of the app or its tests. The photos are made up in code.
 */
abstract class AnimBase {
  @get:Rule val r = createEmptyComposeRule()
  var tag = ""
  lateinit var scen: ActivityScenario<MainActivity>
  lateinit var vm: CamViewModel; lateinit var act: MainActivity
  val out = File(System.getProperty("frames.out")!!)
  /** A made-up scene: sky, hills, a balloon; colour per pixel. */
  private fun scene(k: Int, x: Int, y: Int): Int {
    val bx = 30 + (k * 23) % 70; val by = 34 + (k * 11) % 24; val rr = 17
    if (hypot(x - bx + 0f, y - by + 0f) < rr) return listOf(0xE03A30, 0x30A050, 0x3060E0, 0xF0C030)[k % 4]
    if (y in by + rr..by + rr + 9 && abs(x - bx) < 4) return 0x704020
    val hill = 74 + 9 * sin((x + k * 31) / 17f); if (y > hill) return if (y > hill + 14) 0x3C7A34 else 0x79B050
    val s = y / 80f; return (((90 + 120 * s).toInt()) shl 16) or (((150 + 70 * s).toInt()) shl 8) or 235
  }
  private fun shot(k: Int, ch: Int = -1) = GbPicture.fromLuma(IntArray(128 * 112) { i -> val c = scene(k, i % 128, i / 128); val a = c shr 16 and 255; val b = c shr 8 and 255; val d = c and 255; when (ch) { 0 -> a; 1 -> b; 2 -> d; else -> (a * 3 + b * 6 + d) / 10 } })
  private fun save(n: Int): ByteArray { val b = CameraSave.erasedImage(); val order = ByteArray(30) { if (it < n) it.toByte() else -1 }
    CameraSave.albumBlock(order).let { it.copyInto(b, 0x11B2); it.copyInto(b, 0x11D7) }
    for (s in 0 until n) GbPicture.slotPicture(if (s < 3) shot(0, s) else shot(s)).copyInto(b, 0x2000 + s * 0x1000); return b }
  fun step(ms: Long) { var t = 0L; while (t < ms) { shadows(16); r.mainClock.advanceTimeBy(16); t += 16 } }
  private fun shadows(ms: Long) { Thread.sleep(1); Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)) }
  fun start(vararg p: Pair<String, Any>) {
    r.mainClock.autoAdvance = false
    val app = RuntimeEnvironment.getApplication()
    // The first picture read from a file sets the tool's decoder up, which it can't do from the app's own threads (it aborts).
    File(app.cacheDir, "first.png").let { f -> f.outputStream().use { o -> Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, o) }; android.graphics.BitmapFactory.decodeFile(f.path); f.inputStream().use { android.graphics.BitmapFactory.decodeFileDescriptor(it.fd) } }
    val e = app.getSharedPreferences("settings", 0).edit()
    (listOf<Pair<String, Any>>("gbMode" to true, "gbSounds" to false, "gbGrid" to false, "introOn" to false, "intro" to "OFF", "plainIntro" to false, "backupEffect" to -2) + p).forEach { (k, v) -> when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is String -> e.putString(k, v) } }; e.commit()
    scen = ActivityScenario.launch(MainActivity::class.java); scen.onActivity { act = it }
    vm = ViewModelProvider(act)[CamViewModel::class.java]; vm.introStartedAt = null;
    if (p.any { it.first == "nosave" }) { step(900); return }
    val f = File(app.cacheDir, "demo.sav"); f.writeBytes(save(9)); step(300); vm.openSaveFile(Uri.fromFile(f)); step(1500)
  }
  fun frame(): Bitmap { val v = act.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); return b }
  /** [n] frames [every] ms apart on one sheet. */
  fun sheet(name: String, n: Int, every: Long, cols: Int = 8, k: Int = 5) {
    var o: Bitmap? = null; lateinit var c: android.graphics.Canvas; val p = Paint(Paint.FILTER_BITMAP_FLAG)
    for (i in 0 until n) { val f = frame(); val w = f.width / k; val h = f.height / k
      if (o == null) { o = Bitmap.createBitmap(cols * (w + 6), ((n + cols - 1) / cols) * (h + 6), Bitmap.Config.ARGB_8888); c = android.graphics.Canvas(o); c.drawColor(0xFF808080.toInt()) }
      c.drawBitmap(Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(f, w * 2, h * 2, true), w, h, true), ((i % cols) * (w + 6)).toFloat(), ((i / cols) * (h + 6)).toFloat(), p); step(every) }
    File(out, "$name$tag.png").outputStream().use { o!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
  fun tap(t: String) { r.onAllNodesWithText(t).onFirst().performClick(); step(700) }
  val photos get() = vm.save!!.photos.filter { !it.deleted }
  fun page() { start(); sheet("page", 1, 16, 1, 2) }
  fun keepRight() { start(); vm.addToLibrary(photos.take(1)); step(1500); sheet("keepRight", 24, 100) }
  fun keepLeft() { start("menuRight" to false); vm.addToLibrary(photos.take(1)); step(1500); sheet("keepLeft", 24, 100) }
  fun folder() { start("saveStyle" to 0); vm.previewSave(); step(16); sheet("folder", 24, 48) }
  fun combineStack() = combineLook(1)
  fun combineSpin() = combineLook(2)
  fun combine() = combineLook(0)
  fun combineLook(look: Int) { start("combineLook" to look); val l = ColorCombine.Layers(128, 112, listOf(photos[0].pixels, photos[1].pixels, photos[2].pixels, null))
    vm.keepColor(l, null, photos.take(3), ColorCombine.Channel.entries.take(3)); step(200); sheet("combine$look", 32, 80) }
  /** Combine in the Player theme: glass blocks flying together, the result a glass block. */
  fun combinePlayer() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(1500); vm.message = null
    val l = ColorCombine.Layers(128, 112, listOf(photos[0].pixels, photos[1].pixels, photos[2].pixels, null))
    vm.keepColor(l, null, photos.take(3), ColorCombine.Channel.entries.take(3)); step(200); sheet("combinePlayer", 24, 100) }
  fun drawer() { vm.askPeek() }
  fun arrive() { start(); vm.addToLibrary(photos.take(2)); step(200); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(50); sheet("arrive", 24, 60) }
  fun land() { start("menuRight" to false); vm.addToLibrary(photos.take(1)); step(1500); sheet("land", 16, 100, 4, 4) }
  fun folder3() { start("saveStyle" to 0); vm.viewModelScopeSave(photos); step(16); sheet("folder3", 24, 60) }
  fun lib() { start(); vm.addToLibrary(photos.take(3)); step(200); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(5000)
    val l = vm.libraryPhotos; vm.keepColor(ColorCombine.Layers(128, 112, l.map { it.pixels } + null), null, l, ColorCombine.Channel.entries.take(3)); step(200); sheet("lib", 40, 80) }
  fun CamViewModel.viewModelScopeSave(p: List<CameraSave.Photo>) { kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) { playSave(SaveFx.Kind.PHOTO, p) } }
  fun libPage(n: Int) { start(); vm.addToLibrary(photos.take(n)); step(200); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(5000) }
  fun pano() { libPage(3); val l = vm.libraryPhotos; val m = Merge.panorama(l.map { Triple(it.pixels, it.width, it.height) }, false)
    vm.keepMerged(m.first, m.second, m.third, "Panorama", l, null, CombineMix.BESIDE); step(200); sheet("pano", 32, 90) }
  fun landLeft() { start("menuRight" to false); vm.addToLibrary(photos.take(1)); step(1600); sheet("landLeft", 12, 80, 3, 5) }
  fun landRight() { start(); vm.addToLibrary(photos.take(1)); step(1600); sheet("landRight", 12, 80, 3, 5) }
  fun phone() { start("saveStyle" to 1); vm.previewSave(); step(16); sheet("phone", 24, 48) }
  fun dropStyle() { start("saveStyle" to 2); vm.previewSave(); step(16); sheet("dropStyle", 24, 48) }
  fun bits() { start("sendLook" to 3); vm.addToLibrary(photos.take(1)); step(100); sheet("bits", 32, 90) }
  fun shortSend() { start("sendLook" to 1, "menuRight" to false); vm.addToLibrary(photos.take(2)); step(100); sheet("shortSend", 24, 80) }
  fun plain() { start("gbMode" to false); vm.addToLibrary(photos.take(2)); step(600); sheet("plain", 1, 16, 1, 2) }
  fun flip() { libPage(3); vm.keepAnimation(vm.libraryPhotos, 250); step(200); sheet("flip", 24, 90) }
  fun away() { start(); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(600); vm.addToLibrary(photos.take(3)); step(50); sheet("away", 24, 60) }
  /** Every page and the main dialogs, one picture each. */
  fun go(p: String) { r.onAllNodes(hasText("MENU") and hasClickAction()).onFirst().performClick(); step(900); r.onAllNodes(hasText(p, ignoreCase = true) and hasClickAction()).onLast().performClick(); step(900) }
  fun shots(gb: Boolean) { start("gbMode" to gb, "phoneCamera" to true)
    val all = mutableListOf<Bitmap>(); fun snap() { step(400); all += frame() }
    fun menu(p: String) { (if (gb) r.onAllNodes(hasText("MENU") and hasClickAction()) else r.onAllNodes(hasContentDescription("Menu"))).onFirst().performClick(); step(1200); if (p == "Library") snap()
      r.onAllNodes(hasText(p, ignoreCase = true) and hasClickAction()).onLast().performClick(); step(1200) }
    snap(); menu("Library"); snap(); menu("Camera"); snap(); menu("Settings"); snap()
    for (n in listOf("Look", "Effects", "Cartridge", "Printers", "Library", "About")) runCatching { r.onAllNodes(hasText(n, ignoreCase = true, substring = true) and hasClickAction()).onLast().performClick(); snap(); r.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }; step(600) }
    val k = 3; val w = all[0].width / k; val h = all[0].height / k; val cols = 6
    val o = Bitmap.createBitmap(cols * (w + 8), ((all.size + cols - 1) / cols) * (h + 8), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); c.drawColor(0xFF808080.toInt())
    all.forEachIndexed { i, f -> c.drawBitmap(Bitmap.createScaledBitmap(f, w, h, true), (i % cols) * (w + 8f), (i / cols) * (h + 8f), null) }
    File(out, "shots$tag$gb.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun pagesGb() = shots(true)
  fun pagesPlain() = shots(false)
  fun printers() { start(); vm.addPrinter(SavedPrinter(PrinterModel.EPSON, "Receipt printer", "192.0.2.10", 9100, PrinterModel.EPSON.media.first().id)); step(200)
    r.onAllNodes(hasText("MENU") and hasClickAction()).onFirst().performClick(); step(900); r.onAllNodes(hasText("SETTINGS", ignoreCase = true) and hasClickAction()).onLast().performClick(); step(900)
    r.onAllNodes(hasText("Printers", ignoreCase = true, substring = true) and hasClickAction()).onLast().performClick(); step(900)
    r.onAllNodes(hasText("Calibrate", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(600); pop("printers") }
  /** The pop-up in front, on its own. */
  fun pop(name: String) { val v = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(b).let { it.drawColor(0xFF808080.toInt()); v.draw(it) }
    val o = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true); File(out, "$name$tag.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** A long view photographed three times, a bit over each other. */
  fun cuts(): List<CameraSave.Photo> { val rnd = java.util.Random(4); val hills = FloatArray(400) { 60f + 14f * kotlin.math.sin(it / 23f) + 7f * kotlin.math.sin(it / 9f) }
    val trees = List(14) { Triple(rnd.nextInt(330), 30 + rnd.nextInt(35), 5 + rnd.nextInt(9)) }
    fun at(x: Int, y: Int): Int { if (trees.any { (tx, ty, r) -> val dx = x - tx; val dy = y - ty; dx * dx + dy * dy < r * r || (kotlin.math.abs(dx) < 2 && dy in 0..30) }) return 3
      return if (y > hills[x] + 25) 3 else if (y > hills[x]) 2 else if ((x + y) % 2 == 0 && y > 30) 1 else 0 }
    return listOf(0 to 4, 92 to 8, 190 to 3).mapIndexed { i, (ox, oy) -> CameraSave.Photo(80 + i, -1, 128, 112, ByteArray(128 * 112) { at(ox + it % 128, oy + it / 128).toByte() }, deleted = false, empty = false) } }
  fun merge() { libPage(3); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600)
    r.onAllNodes(hasText("Add…", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(400); pop("merge") }
  /** Dragging the photos of a panorama against each other, side by side and stacked, in a few looks. */
  fun panoDrag() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later"); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(900)
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.merging = null; vm.pickTheme(t) }; step(900); r.runOnUiThread { vm.merging = cuts() }; step(600)
      r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1200); step(600)
      fun shot(n: String) { pop("tmp"); got += "${t.label} $n" to android.graphics.BitmapFactory.decodeFile(File(out, "tmp.png").path) }
      shot("matched"); val img = r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Panorama")).onFirst()
      img.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.9f, height * 0.5f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-width * 0.02f, height * 0.02f)) }; up() }; step(400); shot("last left")
      img.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.5f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-width * 0.02f, 0f)) }; up() }; step(400); shot("first left")
      r.onAllNodes(hasText("1 + 2") and hasClickAction()).onFirst().performClick(); step(300); shot("first join")
      r.onAllNodes(hasText("Stacked", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1200); step(600)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Panorama")).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.9f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(0f, -height * 0.02f)) }; up() }; step(400); shot("stacked up") }
    File(out, "tmp.png").delete(); board("panoDrag", 2, 5) }
  fun mergePlain() { start("gbMode" to false); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600); pop("mergePlain") }
  /** Merge… → Montage → Face on three library photos, then keeping it (the pieces fly into their parts). */
  fun montage() { libPage(3); vm.mergeStart = Merge.Mode.MONTAGE; vm.merging = vm.libraryPhotos; step(600); pop("montage0")
    r.onAllNodes(hasText("Quarters", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(300); pop("montage")
    r.onAllNodes(hasText("Keep in library", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(16); sheet("montageFly", 32, 70) }
  /** Keeping the matched panorama, then Edit on it. */
  fun joined() { libPage(3); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600)
    r.onAllNodes(hasText("Keep in library", ignoreCase = true) and hasClickAction()).onLast().performClick(); step(300); sheet("joined", 24, 110)
    step(2000); vm.editMerge(vm.libraryPhotos.first { it.parts != null }); Thread.sleep(1200); step(800); pop("edit") }
  fun full(name: String) { val f = frame(); File(out, "rm-$name.png").outputStream().use { f.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Pictures for the README. */
  fun readme() { start(); step(500); full("cart")
    vm.addToLibrary(photos.take(5)); step(300); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(5000)
    // The same view through red, green and blue, as one colour picture, and a matched panorama.
    val v = cuts(); val n = 128 * 112
    fun px(f: (Int, Int) -> Int) = ByteArray(n) { f(it % 128, it / 128).coerceIn(0, 3).toByte() }
    fun hill(x: Int) = 66f + 12f * kotlin.math.sin(x / 17f)
    fun sun(x: Int, y: Int): Boolean = (x - 92) * (x - 92) + (y - 28) * (y - 28) - 200 < 0
    val red = px { x, y -> if (sun(x, y)) 0 else if (y > hill(x) + 20) 3 else if (y > hill(x)) 2 else (if ((x + y) % 2 == 0) 2 else 1) }
    val grn = px { x, y -> if (sun(x, y)) 1 else if (y > hill(x) + 20) 2 else if (y > hill(x)) 1 else 1 }
    val blu = px { x, y -> if (sun(x, y)) 3 else if (y > hill(x)) 3 else 0 }
    val sizes = v.map { Triple(it.pixels, it.width, it.height) }; val joins = sizes.zipWithNext { a, b -> Merge.bestJoin(a, b, false) }
    val (ppx, pw, ph) = Merge.panorama(sizes, false, joins)
    Library.addMerged(act, ppx, pw, ph, "Panorama", v); Library.addColor(act, ColorCombine.Layers(128, 112, listOf(red, grn, blu, null)), now = System.currentTimeMillis() + 5)
    vm.javaClass.declaredMethods.first { it.name.startsWith("setLibrary") }.apply { isAccessible = true }.invoke(vm, Library.load(act)); step(6000); full("library")
    vm.merging = v; step(600); r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onLast().performClick(); Thread.sleep(1200); step(600); val w = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
    val b = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888); w.draw(android.graphics.Canvas(b)); File(out, "rm-merge.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    vm.merging = null; step(400) }
  fun readmePlain() { start("gbMode" to false); step(500); full("plain") }
  /** A colour picture coming apart into its shots, and an animation into its photos. */
  fun splitColor() { libPage(2); val c = shots(); vm.keepColor(c); step(4000); vm.splitColor(vm.library.first { it.color != null }.id); sheet("splitColor", 24, 70) }
  fun splitAnim() { libPage(2); vm.keepAnimation(photos.drop(3).take(3), 250); step(6000); vm.splitParts(vm.library.first { it.parts != null }.id); sheet("splitAnim", 24, 70) }
  fun shots(): ColorCombine.Layers = ColorCombine.Layers(128, 112, listOf(shot(0, 0), shot(0, 1), shot(0, 2), null))
  /** Erasing everything with the wipe. */
  fun wipe() { start(); vm.pickEraseLook(EraseLook.WIPE); step(100)
    val f = vm.javaClass.getDeclaredField("wiping\$delegate"); f.isAccessible = true
    @Suppress("UNCHECKED_CAST") (f.get(vm) as androidx.compose.runtime.MutableState<Wiping?>).value = Wiping(photos.map { it.index }.toSet()); sheet("wipe", 16, 70) }
  /** Every cable, glass and kind of TV, a corner of a grey and a colour photo. */
  fun crts() { start(); val c = shots(); val tv = LcdSpec(true, crt = true)
    val looks = listOf(tv, tv.copy(cable = Cable.COMPONENT), tv.copy(cable = Cable.S_VIDEO), tv.copy(cable = Cable.COMPOSITE), tv.copy(cable = Cable.COMPOSITE, pal = true), tv.copy(mask = Mask.SLOTS), tv.copy(mask = Mask.DOTS))
    val o = Bitmap.createBitmap(looks.size * 390, 2 * 390, Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(o)
    looks.forEachIndexed { i, l -> listOf(photos[0], CameraSave.Photo(0, -1, 128, 112, c.grey(), false, false, color = c)).forEachIndexed { j, p ->
      val b = PhotoRenderer.export(p, Palettes.builtIn.first(), 6, FrameMode.NONE, null, null, lcd = l); cv.drawBitmap(b, android.graphics.Rect(120, 120, 500, 500), android.graphics.Rect(i * 390, j * 390, i * 390 + 380, j * 390 + 380), null) } }
    File(out, "crts.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Hold a photo, slide down over the others, wait at the edge (it scrolls along), and slide back a bit. */
  fun dragPick() { many(30); fun tile(i: Int) = r.onAllNodes(hasContentDescription(photos[i].title) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    val from = tile(0); val to = androidx.compose.ui.geometry.Offset(from.x, act.resources.displayMetrics.heightPixels * 0.6f)
    r.onRoot().performTouchInput { down(from) }; step(800); snap("held")
    r.onRoot().performTouchInput { for (k in 1..6) moveTo(from + (to - from) * (k / 6f)) }; step(300); snap("slid")
    val low = androidx.compose.ui.geometry.Offset(tile(1).x, act.resources.displayMetrics.heightPixels * 0.8f); r.onRoot().performTouchInput { moveTo(low) }; step(900); snap("edge")
    r.onRoot().performTouchInput { moveTo(to) }; step(300); snap("back"); r.onRoot().performTouchInput { up() }; step(500); snap("let go"); board("dragPick", 3, 5) }
  private fun goes(look: Int, name: String) { start("deleteLook" to look); hit("Later"); vm.previewDelete(photos[4].index); step(16); sheet(name, 16, if (look == 1) 80 else 50, 8, 5) }
  private fun jumps(n: Int, name: String, look: Int = 2) { many(30, "bundleLook" to look); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(n), move = true) }; step(16); sheet(name, 24, if (n > 9) 90 else 75, 8, 5) }
  fun jumpFew() = jumps(4, "jumpFew")
  fun jumpMany() = jumps(14, "jumpMany")
  fun gulpFront() = jumps(9, "gulpFront", 1)
  /** Effects tapped at random moments, also while the menu is sliding, and the menu itself: it always comes to rest shut. */
  private fun fuzz(part: Int) { start(); hit("Later"); vm.openSettings("EFFECTS"); step(300); val log = StringBuilder(); vm.pickSendLook(SendLook.FULL)
    for (seed in part * 100 until part * 100 + 10) { val r2 = java.util.Random(seed.toLong()); val did = mutableListOf<String>()
      repeat(2 + r2.nextInt(4)) { val k = r2.nextInt(9); did += "$k"
        r.runOnUiThread { when (k) { 0 -> { vm.pickSendLook(SendLook.shown[r2.nextInt(SendLook.shown.size)]); vm.previewSend() }; 1 -> { vm.pickBundleLook(BundleLook.entries[r2.nextInt(3)]); vm.previewBundle() }; 2 -> vm.previewCart()
          3 -> vm.previewMove(); 4 -> { vm.pickHitLook(LibraryHit.entries[r2.nextInt(LibraryHit.entries.size)]); vm.previewLanding() }; 5 -> vm.previewCombine(); 6 -> vm.pickPageLook(PageLook.entries[r2.nextInt(PageLook.entries.size)]); 7 -> vm.togglePeekMenu(); else -> vm.previewSave() } }
        val w = listOf(30L, 120L, 400L, 900L, 1600L, 2600L)[r2.nextInt(6)]; did += "+$w"; step(w) }
      if (!vm.peekMenu) r.runOnUiThread { vm.togglePeekMenu() }
      step(9000); log.append("$seed ${if (vm.menuPeek || kotlin.math.abs(vm.pageShift) >= 1f) "STUCK" else "ok"} shift ${vm.pageShift} $did\n"); r.runOnUiThread { vm.menuPeek = false }; step(1500) }
    File(out, "fuzz$part.txt").writeText(log.toString()) }
  fun fuzz0() = fuzz(0)
  fun fuzz1() = fuzz(1)
  fun fuzz2() = fuzz(2)
  /** Scrolled down first, so there are photos where the envelope, box or truck comes: they get out of its way. */
  private fun under(name: String, look: Int, n: Int, truck: Boolean = false) { many(30, "bundleLook" to look); step(3500); drag(420f); step(900); val p = vm.save!!.photos.filter { !it.deleted }.sortedBy { it.index }.drop(6).take(n)
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(p, move = true, truck = truck) }; sheet(name, 24, 70, 8) }
  fun underGulp() = under("underGulp", 1, 9)
  fun underHop() = under("underHop", 2, 14)
  fun underTruck() = under("underTruck", 0, 18, truck = true)
  private fun underSave(style: Int, name: String) { many(30, "saveStyle" to style); step(3500); drag(420f); step(900); val p = vm.save!!.photos.filter { !it.deleted }.sortedBy { it.index }.drop(9).take(9)
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSave(SaveFx.Kind.PHOTO, p) }; sheet(name, 24, 80, 8) }
  fun underBook() = underSave(4, "underBook")
  fun underFolder() = underSave(0, "underFolder")
  /** Three filter shots of one picture among others: pointed out over the grid; tapping opens Combine. */
  fun colorSet() { start(); hit("Later"); val b = save(6)
    // Three filter shots of one scene, then three quite different ones.
    for (n in 3 until 6) GbPicture.slotPicture(ByteArray(128 * 112) { i -> val x = i % 128; val y = i / 128; (((x * (n - 1) + y * (n % 3 + 1)) / 24 + (hypot(x - 30f * (n - 2), y - 50f) / (6 * n)).toInt()) % 4).toByte() }).copyInto(b, 0x2000 + n * 0x1000)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "set.sav"); f.writeBytes(b); vm.openSaveFile(Uri.fromFile(f)); step(2500); snap("found"); hit("Color set 01–03", last = false); step(1500); snap("open"); board("colorSet", 1, 2) }
  /** Nothing says Super Game Boy until there's a border. */
  fun superHidden() { start(); hit("Later"); hit(photos[0].title, last = false); step(900); snap("viewer"); back(); toPage("Settings"); hit("Look"); step(600); snap("look"); board("superHidden", 1, 2) }
  fun superShown() { withBorders(); hit(photos[0].title, last = false); step(900); hit("Palette"); step(500); snap("viewer"); back(); toPage("Settings"); hit("Look"); step(600); snap("look"); board("superShown", 1, 2) }
  /** Only the Combining colors styles, one tapped while another is at any point. */
  fun fuzzCombine() { start(); hit("Later"); vm.openSettings("EFFECTS"); step(300); val log = StringBuilder()
    for (look in CombineLook.entries) for (wait in listOf(1200L, 1700L, 2100L, 2400L, 2700L, 3000L, 3300L)) { r.runOnUiThread { vm.pickCombineLook(CombineLook.entries[0]); vm.previewCombine() }; step(wait)
      r.runOnUiThread { vm.pickCombineLook(look); vm.previewCombine() }; step(7000)
      log.append("$look after $wait ${if (vm.menuPeek || kotlin.math.abs(vm.pageShift) >= 1f) "STUCK" else "ok"} shift ${vm.pageShift}\n"); r.runOnUiThread { vm.menuPeek = false }; step(1500) }
    File(out, "fuzzCombine.txt").writeText(log.toString()) }
  /** Two menu items tapped right after each other. */
  fun twoTaps() { start("pageLook" to 0); hit("Later"); hit("MENU", last = false); step(900)
    fun tap(t: String) = r.onAllNodes(hasText(t, ignoreCase = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    tap("Camera"); step(60); tap("Settings"); step(3000); File(out, "twoTaps.txt").writeText("shift ${vm.pageShift}") }
  fun delShred() = goes(1, "delShred")
  fun delFall() = goes(2, "delFall")
  fun develop() { start("reviveLook" to 1); hit("Later"); vm.previewRevive(photos[4].index); step(16); sheet("develop", 12, 80, 6, 5) }
  fun wipeScroll() { many(30, "eraseLook" to 1); val all = (0 until 30).toSet(); vm.previewErase(*all.toIntArray()); step(250); drag(500f); sheet("wipeScroll", 24, 40, 8, 5) }
  /** Scrolled back up halfway: what had been rubbed out stays so, and the bar goes along. */
  fun wipeBack() { many(30, "eraseLook" to 1); step(3000); drag(500f); step(900); vm.previewErase(*(0 until 30).toList().toIntArray()); step(380); drag(-300f); sheet("wipeBack", 24, 40, 8, 5) }
  fun framesTab() { withBorders(); vm.framesCame(fakeRom()); step(5000); hit("MENU"); step(900); snap("menu"); hit("Frames"); step(1200); snap("page"); hit("MADE UP GAME 2"); step(500); snap("picked"); r.onAllNodes(hasContentDescription("Edit", substring = true) and hasClickAction()).onFirst().performClick(); step(400); snap("edit"); hit("None"); step(300); hit("My frame"); step(500); snap("mine"); hit("MADE UP GAME", long = true); step(300); snap("held"); hit("Delete"); step(700); snap("deleted"); hit("Undo"); step(500); snap("undone"); board("framesTab", 2, 5) }
  fun framesTabPlain() { withBorders("gbMode" to false); vm.framesCame(fakeRom()); step(1500); toPage("Frames"); step(900); snap("page"); hit("Camera 1"); step(500); snap("picked"); board("framesTabPlain", 2, 2) }
  /** Asked for: on to the Frames page, where they land. */
  fun framesAsked() { start(); hit("Later"); vm.framesCame(fakeRom(), asked = true); step(60); sheet("framesAsked", 36, 110, 9) }
  fun themes() { for (i in listOf("GBC", "GBA", "SGB")) { start("theme" to i, "introOn" to false); step(400); snap("$i page"); hit("MENU"); step(900); snap("$i menu"); back(); step(700); hit(photos[0].title, last = false, long = true); step(400); snap("$i picked"); back() }; board("themes", 3, 5) }
  /** Game colours come back with their border; a border without them shows the palette from before. */
  fun gamePals() { withBorders("palette" to 0); val g = vm.palettes.indexOfFirst { it.name == "Game 1" }; vm.selectPalette(g); val l = arrayListOf(vm.palette.name); vm.pickAround(6L); l += vm.palette.name; vm.pickAround(0L); l += vm.palette.name; vm.pickAround(5L); l += vm.palette.name; File(out, "gamePals.txt").writeText(l.joinToString())
    hit(photos[0].title, last = false); step(600); hit("SGB border"); step(700); snap("strip"); hit("MADE UP GAME 2"); step(600); snap("without"); val c = shots(); board("gamePals", 2, 2) }
  fun tvChips() { start("lcd" to "true,1,false,true,true,true,3,0,false"); hit("Later"); hit(photos[0].title, last = false); step(900); snap("viewer"); hit("Glass: Stripes"); step(300); snap("glass"); board("tvChips", 2, 2) }
  fun crt() { start(); val c = shots()
    val pics = listOf(PhotoRenderer.export(photos[0], vm.palette, 6, FrameMode.NONE, null, null, lcd = LcdSpec(true, crt = true)),
      PhotoRenderer.export(CameraSave.Photo(0, -1, 128, 112, c.grey(), false, false, color = c), vm.palette, 6, FrameMode.NONE, null, null, lcd = LcdSpec(true, crt = true)))
    val o = Bitmap.createBitmap(pics[0].width * 2 + 12, pics[0].height, Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(o); cv.drawBitmap(pics[0], 0f, 0f, null); cv.drawBitmap(pics[1], pics[0].width + 12f, 0f, null)
    File(out, "crt.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun effects() { start(); r.onAllNodes(hasText("MENU") and hasClickAction()).onFirst().performClick(); step(900); r.onAllNodes(hasText("SETTINGS", ignoreCase = true) and hasClickAction()).onLast().performClick(); step(900)
    r.onAllNodes(hasText("Effects", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(700)
    r.onAllNodes(hasText("Wipe", ignoreCase = true) and hasClickAction()).onFirst().performClick(); sheet("effects", 16, 110) }
  /** The photo viewer, scrolled down to its controls, and the border editor. */
  fun viewer() { libPage(1);
    r.onAllNodes(hasClickAction() and hasContentDescription(vm.libraryPhotos[0].title)).onFirst().performClick(); Thread.sleep(400); step(900)
    r.onAllNodes(hasText("CRT", ignoreCase = true)).onFirst().performScrollTo().performClick(); repeat(8) { Thread.sleep(300); step(200) }; val t0 = System.nanoTime(); repeat(3) { CrtRenderer.renderPixels(IntArray(160 * 144) { it * 7919 }, 160, 144, 10) }; File(out, "time.txt").writeText("${(System.nanoTime() - t0) / 3000000} ms"); pop("viewer") }
  // ----- every page and pop-up, one picture each -----
  val got = mutableListOf<Pair<String, Bitmap>>(); val missed = mutableListOf<String>()
  /** What's in front: the newest open pop-up, else the page. */
  fun front(): Bitmap { val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }?.window?.decorView; return if (d == null || d.width == 0) frame()
    else Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).let { it.drawColor(0xFF808080.toInt()); d.draw(it) } } }
  fun snap(name: String) { Thread.sleep(250); step(500); got += name to front() }
  fun hit(t: String, last: Boolean = true, long: Boolean = false) { try { val n = r.onAllNodes((hasText(t, ignoreCase = true) or hasContentDescription(t, ignoreCase = true)) and hasClickAction()).let { if (last) it.onLast() else it.onFirst() }
      n.performSemanticsAction(if (long) androidx.compose.ui.semantics.SemanticsActions.OnLongClick else androidx.compose.ui.semantics.SemanticsActions.OnClick); step(900) } catch (e: Throwable) { missed += t } }
  /** [hit] without the wait after it, to see what it starts. */
  fun now(t: String) { r.onAllNodes((hasText(t, ignoreCase = true) or hasContentDescription(t, ignoreCase = true)) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
  fun back() { val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }; r.runOnUiThread { if (d is androidx.activity.ComponentDialog) d.onBackPressedDispatcher.onBackPressed() else act.onBackPressedDispatcher.onBackPressed() }; step(700) }
  fun board(name: String, k: Int, cols: Int) { val w = got.maxOf { it.second.width } / k; val hs = got.chunked(cols).map { row -> row.maxOf { it.second.height } / k + 30 }
    val o = Bitmap.createBitmap(cols * (w + 10), hs.sum(), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); c.drawColor(0xFF606060.toInt()); val t = Paint().apply { color = -1; textSize = 20f }; var y = 0f
    got.chunked(cols).forEachIndexed { ri, row -> row.forEachIndexed { i, (n, b) -> c.drawText(n, i * (w + 10f) + 4, y + 21, t); c.drawBitmap(Bitmap.createScaledBitmap(b, b.width / k, b.height / k, true), i * (w + 10f), y + 28, null) }; y += hs[ri] }
    File(out, "$name$tag.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) }; if (missed.isNotEmpty()) File(out, "$name$tag-missed.txt").writeText(missed.joinToString()) }
  fun toPage(p: String) { hit("MENU", last = false); step(500); pick(p) }
  /** The menu's own item [p], not a button on the page with the same name: the menu is at the right edge. */
  fun pick(p: String) { try { val all = r.onAllNodes(hasText(p, ignoreCase = true) and hasClickAction()); val n = all.fetchSemanticsNodes(); val k = n.indices.maxByOrNull { n[it].boundsInRoot.left } ?: error("none"); all[k].performClick(); step(700) } catch (e: Throwable) { missed += p } }
  /** The same app sounds in each console's voice (Game Boy, Advance, Player), as one WAV each. */
  fun eraSounds() { for (e in listOf(IntroStyle.DMG, IntroStyle.GBA, IntroStyle.GBP)) { val fx = SoundFx().also { it.era = e }
      val gap = ShortArray(22050 / 4); val pcm = listOf(Sfx.CLICK, Sfx.OPEN, Sfx.CLOSE, Sfx.POP, Sfx.SAVED, Sfx.SHUTTER, Sfx.DELETED, Sfx.PRINT, Sfx.HEAVENLY).flatMap { fx.synth(it).toList() + gap.toList() }
      val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
      b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
      pcm.forEach { b.putShort(it) }; File(out, "sounds_${e.label}.wav").writeBytes(b.array()) } }
  /** The Player look: which sound each tap and close asks for (dock balls, dock menu, buttons, windows, switches). */
  fun playerTaps() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("theme" to "GBP"); val got = mutableListOf<Sfx>(); vm.heard = { got += it }
    fun did(what: String, act: () -> Unit) { got.clear(); act(); step(900); println("TAPS $what: ${got.joinToString()}") }
    did("dock Library") { hit("Library", last = false) }
    did("dock Cartridge") { hit("Cartridge", last = false) }
    did("Menu open") { hit("Menu", last = false) }
    did("Menu shut") { hit("Menu", last = false) }
    did("photo open") { hit(photos[0].title, last = false) }
    did("photo back") { back() }
    did("dock Settings") { hit("Settings", last = false) }
    did("Look") { hit("Look", last = false) }
    did("switch") { try { r.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performClick() } catch (e: Throwable) { println("TAPS no switch $e") } }
    did("back") { back() }
  }
  /** Play on the Songs page: the user's own LSDj (lsdj.gb next to the output folder, never in the repo) plays a real song (prj/). */
  fun songPlay() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("PLAY none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      var sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song)
      files.forEach { sav = sav.with(LsdjSave.readFile(it.readBytes()))!!.first }
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      println("PLAY nodes=${r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Play Not saved yet")).fetchSemanticsNodes().size} songs=${vm.lsdj?.songs?.size} rom=${vm.lsdjRomName}"); r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Play Not saved yet")).onFirst().performClick(); step(300); if (vm.playingSong == null) { println("PLAY direct"); r.runOnUiThread { vm.playSong("working", vm.lsdj!!.working()) } }
      for (k in 1..4) { Thread.sleep(500); step(200); println("PLAY ${k * 0.5}s playing=${vm.playingSong} ${vm.playingName} ${vm.playedSecs} message=${vm.message}") }
      snap("playing $gb")
      r.runOnUiThread { vm.skipSong(1) }; Thread.sleep(600); step(300); println("PLAY next: ${vm.playingSong} ${vm.playingName}")
      r.runOnUiThread { vm.stopSong() }; step(400); println("PLAY stopped playing=${vm.playingSong}") }
    board("songPlay", 2, 4) }

  /** A song as audio: the window, then a WAV and an M4A made (needs lsdj.gb and prj/ next to the output folder). */
  fun songAudio() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("AUDIO none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      val sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song)
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("More Not saved yet")).onLast().performClick(); step(400)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Audio Not saved yet")).onLast().performClick(); step(800); snap("audio $gb")
      if (gb) for (wav in listOf(true, false)) { r.runOnUiThread { vm.songAudio(vm.lsdj!!.working(), wav, 20) }
        for (k in 1..40) { Thread.sleep(500); step(100); if (vm.audioProgress == null) break }
        println("AUDIO wav=$wav progress=${vm.audioProgress} message=${vm.message}") }
      back() }
    board("songAudio", 2, 4) }
  /** Record on the music bar: play, record across a skip, stop, the take's window, save it as WAV. */
  fun songRecord() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      var sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song); files.forEach { sav = sav.with(LsdjSave.readFile(it.readBytes()))!!.first }
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.runOnUiThread { val l = vm.lsdj!!; vm.playSong("slot:0", l.file(0), l.songs.map { "slot:${it.slot}" to l.file(it.slot) } + ("working" to l.working())) }; Thread.sleep(400); step(200)
      r.runOnUiThread { vm.toggleRecord() }; Thread.sleep(600); step(200); snap("rec $gb")
      r.runOnUiThread { vm.skipSong(1) }; Thread.sleep(600); step(200)
      r.runOnUiThread { vm.toggleRecord() }; step(600); println("REC $gb take=${vm.take?.let { it.size / 2 / 44100.0 }} secs=${vm.recordedSecs} playing=${vm.playingName}")
      snap("take $gb")
      if (gb) { r.runOnUiThread { vm.keepTake(true) }; for (k in 1..30) { Thread.sleep(300); step(100); if (vm.audioProgress == null && vm.take == null) break }; println("REC saved: ${vm.message} take=${vm.take}") } else r.runOnUiThread { vm.dropTake() }
      r.runOnUiThread { vm.stopSong() }; step(300); back() }
    board("songRecord", 2, 4) }
  /** The Player theme's menu music as a WAV (one whole loop, played twice so the seam can be heard). */
  fun menuMusic() { val t0 = System.nanoTime(); val p = MenuMusic.render(); println("MENU ${p.size / 2 / MenuMusic.RATE} s in ${(System.nanoTime() - t0) / 1_000_000} ms, peak ${p.maxOf { kotlin.math.abs(it.toInt()) }}")
    File(out, "menuMusic.wav").writeBytes(GbApu.wav(p + p, MenuMusic.RATE)) }
  /**
   * The 3DS theme's music as you'd hear it going round the app (ctrMusic.wav): Library, Camera, the camera on (the beat),
   * a colour shot building up, with cues (photos landing, a save, an unlock); the start builds up a part a bar, the 3D slide's drums, something being made, back to the menu. Peak and loudness per stop.
   */
  fun ctrMusic() { val t0 = System.nanoTime()
    val stops = listOf("library" to (CtrMusic.Tune.HOME to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.ARP)), "camera" to (CtrMusic.Tune.CAMERA to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP)), "camera on" to (CtrMusic.Tune.CAMERA to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.BEAT)),
      "color 1" to (CtrMusic.Tune.CAMERA to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.BEAT, CtrMusic.Part.DRUMS)), "color 2" to (CtrMusic.Tune.CAMERA to CtrMusic.Part.entries.toSet()),
      "busy" to (CtrMusic.Tune.BUSY to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.BEAT)), "settings" to (CtrMusic.Tune.CALM to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.LEAD)))
    val m = CtrMusic.Mixer().apply { warm(*CtrMusic.Tune.entries.toTypedArray()) }; val all = ArrayList<Short>(); val chunk = ShortArray(CtrMusic.RATE / 10 * 2)
    for ((name, mix) in stops) { val from = all.size
      repeat(80) { k ->
        // Photos landing during "library", a save in "color 1", an unlock in "settings".
        if (name == "library" && k in 20..60 && k % 4 == 0) m.cue(CtrMusic.Cue.NOTE)
        if (name == "color 1" && k == 30) m.cue(CtrMusic.Cue.FILL)
        if (name == "camera on" && k % 20 == 10) m.cue(CtrMusic.Cue.SNAP)
        if (name == "busy" && k == 40) m.cue(CtrMusic.Cue.DROP)
        if (name == "settings" && k == 20) m.cue(CtrMusic.Cue.FANFARE)
        m.fill(chunk, mix.first, mix.second); chunk.forEach { all += it } }
      val part = all.subList(from, all.size); println("CTRM $name peak ${part.maxOf { kotlin.math.abs(it.toInt()) }} rms ${kotlin.math.sqrt(part.sumOf { it.toDouble() * it } / part.size).toInt()}") }
    println("CTRM ${all.size / 2 / CtrMusic.RATE} s made in ${(System.nanoTime() - t0) / 1_000_000} ms")
    File(out, "ctrMusic.wav").writeBytes(GbApu.wav(all.toShortArray(), CtrMusic.RATE)) }
  /** Settings' calm tune next to the menu's, two times round each (calm.wav, home.wav). */
  fun ctrCalm() { val m = CtrMusic.Mixer().apply { warm(CtrMusic.Tune.CALM, CtrMusic.Tune.HOME) }
    for ((name, t, parts) in listOf(Triple("calm", CtrMusic.Tune.CALM, setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.LEAD)), Triple("home", CtrMusic.Tune.HOME, setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD)))) {
      m.reset(); val all = ArrayList<Short>(); val c = ShortArray(CtrMusic.RATE / 10 * 2); repeat(400) { m.fill(c, t, parts); c.forEach { all += it } }; File(out, "$name.wav").writeBytes(GbApu.wav(all.toShortArray(), CtrMusic.RATE)) } }
  /** The Player theme's own sounds, in stereo, one after another (playerSounds.wav), to compare by ear. */
  fun playerSounds() { val order = listOf(Sfx.CLICK, Sfx.CLICK, Sfx.OPEN, Sfx.CLOSE, Sfx.POP, Sfx.SAVED, Sfx.DELETED, Sfx.DETECTED, Sfx.HEAVENLY, Sfx.SHUTTER, Sfx.PRINT, Sfx.WARNING, Sfx.ERROR, Sfx.STAMP, Sfx.EXPLODE, Sfx.LAND, Sfx.SWISH)
    val gap = ShortArray(PlayerSounds.RATE / 3 * 2); val pcm = order.flatMap { PlayerSounds.sound(it)!!.toList() + gap.toList() }
    val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(PlayerSounds.RATE).putInt(PlayerSounds.RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { b.putShort(it) }; File(out, "playerSounds.wav").writeBytes(b.array())
    order.distinct().forEach { s -> val p = PlayerSounds.sound(s)!!; println("PSND $s ${p.size / 2 * 1000 / PlayerSounds.RATE}ms peak ${p.maxOf { kotlin.math.abs(it.toInt()) }} rms ${kotlin.math.sqrt(p.sumOf { it.toDouble() * it } / p.size).toInt()}") } }
  /** The shutter in every theme, one after another (Game Boy, Color, Advance, Super, Player), as a WAV. */
  fun shutters() { val gap = ShortArray(22050 / 2); val all = ArrayList<Short>()
    for (e in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP)) { val p = SoundFx().also { it.era = e }.synth(Sfx.SHUTTER); println("SHUT $e ${p.size * 1000 / 22050} ms peak ${p.maxOf { kotlin.math.abs(it.toInt()) }}"); all += p.toList(); all += gap.toList() }
    val m = all.toShortArray(); File(out, "shutters.wav").writeBytes(GbApu.wav(ShortArray(m.size * 2) { m[it / 2] }, 22050)) }
  /** The Player intro's sound as a WAV, to listen to without a phone. */
  fun playerSound() { File(out, "playerSound.wav").writeBytes(GbApu.wav(PlayerBoot.render(), PlayerBoot.RATE)) }
  /** The print dialog (one photo, three photos) and the printers list, in Retro mode and plain. */
  fun printPanel() { for (gb in listOf(true, false)) { start("gbMode" to gb); hit("Later"); epson(); vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)); step(200)
    hit(photos[0].title, last = false); hit("Print"); Thread.sleep(500); snap("print $gb"); back(); back()
    toPage("SETTINGS"); hit("Printers"); Thread.sleep(400); snap("printers $gb"); back(); back() }; board("printPanel", 2, 4) }
  /** The printer screens in every look: Print for a photo, the Printers list, Settings → Printers. */
  fun printLooks() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("OFF", "DMG", "SGB", "GBA", "GBP")) {
      start("gbMode" to (look != "OFF"), "intro" to look, "theme" to (if (look == "OFF") "DMG" else look)); hit("Later"); epson()
      vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)); step(200)
      hit(photos[0].title, last = false); step(300); hit("Print"); Thread.sleep(500); step(600); snap("print $look")
      hit("Printers…"); Thread.sleep(400); step(600); snap("printers $look")
      r.runOnUiThread { vm.stopDiscovery() }; step(300); hit("Add by address…"); step(500); snap("search over $look"); scen.close(); step(200) }
    board("printLooks", 3, 7) }
  /** Saving a photo, its original and a GIF: each says where it went (printed). */
  fun saveCheck() { start(); hit("Later")
    for ((what, go) in listOf<Pair<String, () -> Any>>("photo" to { vm.savePhoto(photos[0]) }, "original" to { vm.saveOriginal(photos[0]) }, "gif" to { vm.saveGif(photos.take(3), 200) })) {
      vm.message = null; r.runOnUiThread { go() }; var seen: String? = null; repeat(30) { step(200); if (seen == null) seen = vm.message }; println("SAVECHECK $what: $seen") }
    snap("after"); board("saveCheck", 3, 1) }
  /** Making photos and a GIF ready to share: the URIs come back (printed). */
  fun shareCheck() { start(); hit("Later")
    val all = kotlinx.coroutines.runBlocking { vm.shareAllUris(photos.take(2)) }; println("SHARECHECK photos: ${all?.size} ${vm.message}")
    val gif = kotlinx.coroutines.runBlocking { vm.gifUri(photos.take(3), 200) }; println("SHARECHECK gif: ${gif != null} ${vm.message}")
    snap("after"); board("shareCheck", 3, 1) }
  /** The Player look's plug-in effects: Sparkles and Ring as glass cubes. */
  fun plugCubes() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (l in listOf(PlugLook.SPARKLES, PlugLook.RING)) { start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); step(500)
      r.runOnUiThread { vm.pickPlugLook(l) }; step(60); sheet("plugCubes${l.name}", 12, 100, 12, 3); scen.close(); step(200) } }
  /** The Player look's flying photos as glass blocks: Keep from an open photo, a picture taken, the envelope drop. */
  fun glassFly() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val gbp = arrayOf<Pair<String, Any>>("gbMode" to true, "intro" to "GBP", "theme" to "GBP")
    start(*gbp); hit("Later"); hit(photos[0].title, last = false); step(1500); hit("Keep"); step(16); sheet("glassKeep", 12, 70, 12, 3); scen.close(); step(200)
    start(*gbp, "phoneCamera" to true); hit("Later"); toPage("CAMERA"); step(900); vm.previewShot(vm.finder ?: androidx.compose.ui.geometry.Rect(200f, 400f, 880f, 1000f)); sheet("glassShot", 12, 60, 12, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playExtra(Extra.Kind.POST, List(2) { photos[it] }) }; step(16); sheet("glassPost", 12, 120, 12, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); vm.framesCame(fakeRom()); step(60); sheet("glassFrames", 12, 160, 12, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }; r.runOnUiThread { vm.previewRevive(ps[4].index) }; step(16); sheet("glassRevive", 12, 90, 12, 3); scen.close(); step(200) }
  /** Move all and frames read in, in the Player look (photos as glass blocks in their spots). */
  fun glassSpots() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val gbp = arrayOf<Pair<String, Any>>("gbMode" to true, "intro" to "GBP", "theme" to "GBP")
    start(*gbp); hit("Later"); vm.framesCame(fakeRom()); step(60); sheet("spotFrames", 8, 260, 8, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); r.runOnUiThread { vm.previewMove() }; step(16); sheet("spotMove", 8, 260, 8, 3); scen.close(); step(200) }
  /** Player look: combining with coloured glass, splitting, and the CRT screen (on the Library and in Settings). */
  fun crtAndTint() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val gbp = arrayOf<Pair<String, Any>>("gbMode" to true, "intro" to "GBP", "theme" to "GBP")
    start(*gbp); hit("Later"); r.runOnUiThread { vm.previewCombine() }; step(16); sheet("tintCombine", 10, 140, 10, 3); scen.close(); step(200)
    start(*gbp, "gbGrid" to true); hit("Later"); step(600); snap("crt cartridge"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); snap("crt settings"); hit("Look"); step(900); snap("crt look")
    board("crtScreen", 3, 3); scen.close(); step(200) }
  /** Player look: Jostle, the blocks that won't merge until they do. */
  fun jostle() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "combineLook" to CombineLook.JOSTLE.ordinal); hit("Later"); r.runOnUiThread { vm.previewCombine() }; step(16); sheet("jostle", 24, 110, 12, 3); scen.close(); step(200)
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "combineLook" to CombineLook.JOSTLE.ordinal); hit("Later"); r.runOnUiThread { vm.previewCombine() }; step(16); sheet("bloom", 40, 110, 10, 3); scen.close(); step(200) }
  /** The Player's CRT choices, the Look page, and an open photo (no overlay). */
  fun tvScreens() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (k in TvScreen.entries) { start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "tvScreen" to k.ordinal); hit("Later"); step(600); snap(k.label)
      if (k == TvScreen.PHOSPHOR) { hit(photos[0].title, last = false); step(1500); snap("photo open"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); hit("Look"); step(900); snap("look") }
      scen.close(); step(200) }
    board("tvScreens", 1, 6) }
  /** Every effect style in one look, a few moments of each: the animation sweep's overview. */
  fun matrix(t: IntroStyle) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val glass = t == IntroStyle.GBP
    val list = mutableListOf<Pair<String, () -> Unit>>()
    for (l in DeleteLook.entries - DeleteLook.OFF) list += "delete ${l.label}" to { vm.pickDeleteLook(l); vm.previewDelete(ps[4].index) }
    for (l in EraseLook.entries - EraseLook.OFF) list += "erase ${l.label}" to { vm.pickEraseLook(l); vm.previewErase(ps[6].index, ps[7].index) }
    for (l in ReviveLook.entries - ReviveLook.OFF) list += "revive ${l.label}" to { vm.pickReviveLook(l); vm.previewRevive(ps[4].index) }
    for (l in PlugLook.entries.filter { it.overlay }) list += "plug ${l.label}" to { vm.pickPlugLook(l) }
    if (!glass) for (l in BundleLook.entries) list += "bundle ${l.label}" to { vm.pickBundleLook(l); vm.previewBundle() }
    for (l in CombineLook.shownIn(vm.playerLook, vm.ctrLook) - CombineLook.OFF) list += "combine ${l.label}" to { vm.pickCombineLook(l); vm.previewCombine() }
    for (l in SaveStyle.shownIn(glass) - SaveStyle.OFF) list += "save ${l.label}" to { vm.pickSaveStyle(l); vm.previewSave() }
    list += "print" to { vm.previewPrint() }
    list += "move all" to { vm.previewMove() }
    for ((n, f) in list) { r.runOnUiThread { f() }; step(150); got += "$n 150" to front(); step(300); got += "$n 450" to front(); step(400); got += "$n 850" to front(); step(500); got += "$n 1350" to front(); step(2600) }
    board("matrix${t.name}", 4, 12) }
  /** The styles reworked in 0.4.35, in the Player and 3DS looks. */
  fun reworked() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (t in listOf(IntroStyle.GBP, IntroStyle.CTR)) {
      many(12); r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
      val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
      val list = listOf<Pair<String, () -> Unit>>(
        "shred" to { vm.pickDeleteLook(DeleteLook.SHRED); vm.previewDelete(ps[4].index) },
        "fall" to { vm.pickDeleteLook(DeleteLook.FALL); vm.previewDelete(ps[4].index) },
        "develop" to { vm.pickReviveLook(ReviveLook.DEVELOP); vm.previewRevive(ps[4].index) },
        "wipe" to { vm.pickEraseLook(EraseLook.WIPE); vm.previewErase(ps[6].index, ps[7].index) },
        "combine" to { vm.pickCombineLook(CombineLook.COLLIDE); vm.previewCombine() })
      for ((n, f) in list) { r.runOnUiThread { f() }; for (ms in listOf(120, 220, 260, 300)) { step(ms.toLong()); got += "${t.name} $n" to front() }; step(2600) }
      scen.close(); step(200) }
    board("reworked", 3, 8) }
  /** Bits knocking what they land in: a read into the tile (each look), and a send onto the dock / Library row. */
  fun rattle() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later")
    for (t in listOf(IntroStyle.DMG, IntroStyle.SGB)) {
      r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
      r.runOnUiThread { vm.pickLoadEffect(LoadEffect.BITS); val p = photos.take(3); val l = CamViewModel.LiveRead(3); vm.live = l
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for ((i, q) in p.withIndex()) { kotlinx.coroutines.delay(120); l.photos[i] = q }; kotlinx.coroutines.delay(20000); if (vm.live === l) vm.live = null } }
      step(300)
      for (k in 0 until 12) { step(50); got += "${t.name} read" to front() }; step(2500); r.runOnUiThread { vm.live = null }; step(300) }
    for (t in listOf(IntroStyle.SGB, IntroStyle.DMG)) {
      many(12); r.runOnUiThread { vm.pickTheme(t); vm.pickSendLook(SendLook.BITS) }; step(1200); vm.message = null; step(200)
      r.runOnUiThread { vm.previewSend() }; step(150)
      for (k in 0 until 12) { step(60); got += "${t.name} send" to front() }; step(3000); scen.close(); step(200) }
    board("rattle", 3, 12) }
  /** Settings → Effects in every look: each list with the look's own first; then with two picks of its own. */
  fun fxRows() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200)
    for (t in IntroStyle.entries.drop(1)) { r.runOnUiThread { vm.pickTheme(t); vm.clearFxPicks(); vm.openSettings(null) }; step(700); r.runOnUiThread { vm.openSettings("EFFECTS") }; step(1000); vm.message = null
      got += "${t.label}" to front()
      r.onRoot().performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.25f, durationMillis = 300) }; step(600); got += "${t.label} 2" to front()
      r.runOnUiThread { vm.pickDeleteLook(DeleteLook.FALL); vm.pickCombineLook(CombineLook.SPIN) }; step(500); got += "${t.label} picked" to front()
      println("FX ${t.label}: custom=${vm.fxPicked} load=${vm.loadEffect} send=${vm.sendLookNow} combine=${vm.combineLookNow} page=${vm.pageLook} save=${vm.saveStyleNow}") }
    board("fxRows", 3, 6) }
  /** The button that puts every effect back to the look's own: there with a pick, gone after it's pressed. */
  fun fxReset() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "deleteLook" to 2, "pageLook" to 2); hit("Later"); println("FX kept: ${vm.deleteLook} ${vm.pageLook}")
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200)
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t); vm.pickDeleteLook(DeleteLook.FALL); vm.openSettings(null) }; step(700)
      r.runOnUiThread { vm.openSettings("EFFECTS") }; step(1000); got += "${t.label}" to front()
      hit("Use ${t.label} for all"); step(500); got += "${t.label} pressed" to front(); println("FX ${t.label} after: ${vm.fxPicked} ${vm.deleteLook}") }
    board("fxReset", 3, 6) }
  fun matrixDMG() = matrix(IntroStyle.DMG)
  fun matrixGBP() = matrix(IntroStyle.GBP)
  fun matrixCTR() = matrix(IntroStyle.CTR)
  fun crtFull() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "gbGrid" to true); hit("Later"); step(600); snap("crt"); board("crtFull", 1, 1) }
  /** Edge cases, checked in code (EDGE lines): effects cut short by a rotation or a page switch must still finish. */
  fun edgeCases() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBP", "CTR")) {
      start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(800)
      // 1. Rotated (the screen made again) halfway through sending.
      r.runOnUiThread { vm.previewSend() }; step(300); scen.recreate(); scen.onActivity { act = it }; repeat(60) { step(200) }
      println("EDGE $look rotate-mid-send: fxPlaying=${vm.fxPlaying}")
      // 2. Another page picked halfway through moving all.
      r.runOnUiThread { vm.previewMove() }; step(300); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; repeat(60) { step(200) }
      println("EDGE $look page-mid-move: fxPlaying=${vm.fxPlaying}")
      r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(800)
      // 3. Delete preview twice in a row, then rotate.
      r.runOnUiThread { vm.previewDelete(CameraSave.ERASE_PREVIEW); vm.previewDelete(CameraSave.ERASE_PREVIEW) }; step(200); scen.recreate(); scen.onActivity { act = it }; repeat(40) { step(200) }
      println("EDGE $look double-delete-rotate: fxPlaying=${vm.fxPlaying} exploding=${vm.exploding}")
      // 4. A full cartridge read in, scrolled while it arrives.
      val f = File(RuntimeEnvironment.getApplication().cacheDir, "full.sav"); f.writeBytes(save(30)); vm.openSaveFile(Uri.fromFile(f)); step(300)
      repeat(4) { r.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.3f, durationMillis = 200) }; step(250) }
      repeat(60) { step(200) }; snap("$look full")
      println("EDGE $look full-scrolled: photos=${vm.save?.activeCount} fxPlaying=${vm.fxPlaying} busy=${vm.busy}")
      scen.close(); step(200) }
    board("edgeCases", 3, 3) }
  /** Pulling the reader out: every overlay's ending in a pixel look, the Player and the 3DS. */
  fun unplugs() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later")
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t) }; step(900)
      for (l in listOf(PlugLook.SPARKLES, PlugLook.RING)) { r.runOnUiThread { vm.pickPlugLook(l) }; val was = vm.unplugCount; var w = 0; while (vm.unplugCount == was && w++ < 400) step(16)
        for (k in 0 until 8) { step(if (k == 0) 60 else 96); got += "${t.label} ${l.label} ${60 + k * 96}" to front() }; step(1200) } }
    board("unplugs", 4, 8) }
  /** Blink's unplug: the screen switching off, in the Game Boy and 3DS looks. */
  fun unplugBlink() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(500)
      r.runOnUiThread { vm.pickPlugLook(PlugLook.BLINK) }; step(1150); sheet("unplugBlink$look", 24, 40, 12, 3); println("UNPLUG ${vm.unplugCount}"); scen.close(); step(200) } }
  /** Printers: Remove, then Undo puts it back, in two looks. */
  fun printerUndo() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "CTR")) {
      start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); epson()
      vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)); step(200)
      hit(photos[0].title, last = false); step(300); hit("Print"); Thread.sleep(500); step(600)
      hit("Printers…"); Thread.sleep(400); step(600); r.runOnUiThread { vm.stopDiscovery() }; step(300); snap("before $look")
      hit("Remove"); step(500); snap("removed $look"); hit("Undo"); step(500); snap("undone $look"); scen.close(); step(200) }
    board("printerUndo", 3, 6) }
  /** The Player look's photo cubes: with the old ring halfway back, and without. */
  fun cubeRing() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun save(b: Bitmap, name: String) = java.io.FileOutputStream(File(out, name)).use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) }
    for ((closed, name) in listOf(false to "now", true to "closed")) { PlayerLook.closedFront = closed
      start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); step(1200); snap(name)
      save(frame(), "cube-$name.png")
      hit(photos[0].title, last = false, long = true); step(200)
      File(out, "pick-$name").mkdirs(); repeat(40) { k -> step(48); save(frame(), "pick-$name/%03d.png".format(k)) }
      scen.close(); step(200) }
    PlayerLook.closedFront = false; board("cubeRing", 2, 1) }
  /** The print effect in each look, 100 ms apart. */
  fun printFx() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBC", "SGB", "GBA", "GBP", "CTR")) {
      start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(600)
      vm.previewPrint(); step(16); sheet("printFx-$look", 16, 100, 8, 4); scen.close(); step(200) } }
  /** Settings → Glass front in the Player look, off and on, with the photo blocks after. */
  fun glassSetting() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); step(600)
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); hit("Look"); step(800); snap("setting off")
    r.runOnUiThread { vm.pickGlassFront(true) }; step(600); snap("setting on"); r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(1500); snap("blocks on")
    r.runOnUiThread { vm.pickGlassFront(false) }; step(300); board("glassSetting", 3, 1) }
  /** Every page in every look, for the page-by-page sweep: one row per look. */
  fun tour() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((look, dark) in listOf("OFF" to false, "DMG" to false, "GBC" to false, "SGB" to false, "GBA" to false, "GBP" to false, "CTR" to false, "CTR" to true)) {
      start("gbMode" to (look != "OFF"), "intro" to look, "theme" to (if (look == "OFF") "DMG" else look), "ctrDark" to (if (dark) "DARK" else "LIGHT")); hit("Later"); step(400)
      vm.addToLibrary(photos.take(3)); step(1500); vm.message = null
      val name = look + if (dark) " dark" else ""
      for (pg in listOf(Page.ALBUM, Page.LIBRARY, Page.CAMERA, Page.FRAMES, Page.SONGS, Page.STEREO, Page.SETTINGS)) {
        r.runOnUiThread { vm.wantPage = pg }; step(1400); vm.message = null; step(200); snap("$name ${pg.label}") }
      scen.close(); step(200) }
    board("tour", 4, 7) }
  /** The Player look's empty page: cubes fly in to an envelope; a tap turns them into a question mark and back. */
  fun blockEmpty() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); r.runOnUiThread { vm.wantPage = Page.STEREO }; step(150)
    sheet("blockEmptyIn", 8, 220, 8, 3); step(1500)
    r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("again") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Again" }).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    sheet("blockEmptyTap", 16, 250, 8, 3) }
  /** A cartridge with no photos, in four looks: the same empty page as the Library's. */
  fun emptyCart() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBC", "GBP", "CTR")) { start("nosave" to true, "gbMode" to true, "intro" to look, "theme" to look); hit("Later")
      val f = File(RuntimeEnvironment.getApplication().cacheDir, "empty.sav"); f.writeBytes(save(0)); vm.openSaveFile(Uri.fromFile(f)); step(2500); vm.message = null; step(1500); snap(look); scen.close(); step(200) }
    board("emptyCart", 3, 4) }
  /** The empty page's moth in the 3DS look, light and dark. */
  fun ctrMoth() { for (dark in listOf("LIGHT", "DARK")) { start("gbMode" to true, "intro" to "CTR", "theme" to "CTR", "ctrDark" to dark); hit("Later")
    r.runOnUiThread { vm.wantPage = Page.STEREO }; step(700); sheet("ctrMoth$dark", 8, 330, 8, 2); scen.close(); step(200) } }
  /** The Player look's empty page left alone: frames 40 ms apart for a clip (cubePlay/NNN.png). */
  fun cubePlay() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); r.runOnUiThread { vm.wantPage = Page.STEREO }; step(100)
    File(out, "cubePlay").mkdirs(); repeat(200) { k -> step(40); java.io.FileOutputStream(File(out, "cubePlay/%03d.png".format(k))).use { o -> frame().compress(Bitmap.CompressFormat.PNG, 100, o) } } }
  /** Every Settings page, scrolled through, in a few looks: for reading the whole of it at once. */
  fun settingsTour() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).putBoolean("stereoUnlocked", true).commit()
    for (look in listOf("DMG", "GBP", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); snap("$look list")
      for (pg in listOf("LOOK", "SOUND", "EFFECTS", "CARTRIDGE", "EXTRAS", "ABOUT")) {
        r.runOnUiThread { vm.openSettings(pg) }; step(1000); snap("$look $pg")
        repeat(3) { k -> r.onRoot().performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.25f, durationMillis = 300) }; step(700); snap("$look $pg ${k + 2}") }
        r.runOnUiThread { vm.openSettings(null) }; step(700) }
      scen.close(); step(200) }
    board("settingsTour", 3, 25) }
  /** The empty 3D page in each look: its title and the envelope's size. */
  fun emptyLooks() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBA", "GBP", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.STEREO }; step(5000); snap(look); scen.close(); step(200) }
    board("emptyLooks", 3, 4) }
  /** The Songs page with a made-up LSDj save, in each look. */
  /** 3D photos: the owner's own .MPO files next to the output folder (3ds/, never in the repo): the page, the dialog, every output. */
  /** The 3DS Back tab: coming up as a page opens; held and let go on it; held, slid off and let go (stays); then the way out. */
  fun ctrBack() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; step(1200); vm.message = null; hit("Settings"); step(900)
    val said = mutableListOf<String>(); vm.heard = { said += it.name }
    fun shot(n: String) { val b = front(); val h = b.height; got += n to Bitmap.createBitmap(b, 0, h * 74 / 100, b.width * 6 / 10, h - h * 74 / 100) }
    r.runOnUiThread { vm.openSettings("LOOK") }; for (k in 1..7) { step(64); shot("in ${k * 64}") }; step(900); shot("rest")
    val tab = r.onNode(hasText("Back") and hasClickAction(), useUnmergedTree = false)
    tab.performTouchInput { down(center) }; for (k in 1..4) { step(64); shot("held ${k * 64}") }
    tab.performTouchInput { moveTo(center + androidx.compose.ui.geometry.Offset(width * 2f, -height * 2f)) }; step(300); shot("slid off")
    tab.performTouchInput { up() }; for (k in 1..6) { step(64); shot("dropped ${k * 64}") }; step(900); shot("still here ${vm.settingsPage}")
    tab.performTouchInput { down(center) }; step(200); tab.performTouchInput { up() }; for (k in 1..5) { step(48); shot("out ${k * 48}") }; step(600); shot("gone ${vm.settingsPage}")
    println("HEARD $said"); File(out, "ctrBack.txt").writeText("$said\n"); board("ctrBack", 2, 7) }
  /** Changing LSDj's console both ways while it runs, every frame drawn: the old screen must not read the new machine. */
  fun lsdjSwitch() { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()!!.first(); rom.copyTo(File(RuntimeEnvironment.getApplication().filesDir, "lsdj.gb"), overwrite = true)
    start("nosave" to true, "gbMode" to true, "theme" to "GBC"); vm.message = null
    r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
    r.runOnUiThread { vm.openLsdj() }; for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
    Thread.sleep(3000); step(300); snap("color")
    for (n in listOf("original", "color again")) { r.runOnUiThread { vm.toggleLsdjColor() }; repeat(25) { Thread.sleep(40); step(16); front() }; Thread.sleep(2500); step(300); snap(n) }
    r.runOnUiThread { vm.closeLsdj(false) }; step(300); board("lsdjSwitch", 3, 3) }
  /** The menu or dock in every theme, with Songs in it. */
  fun menuOrder() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBC", "GBA", "SGB", "GBP", "CTR", null)) { start("gbMode" to (look != null), "theme" to (look ?: "DMG"), "songsUnlocked" to true); hit("Later"); vm.message = null; step(1500)
      if (!vm.docked) { hit("MENU", last = false); step(600) }; snap(look ?: "plain"); scen.close() }
    board("menuOrder", 2, 7) }
  /** The 3DS start-up going, then the app building up after it; and when each is heard. */
  fun ctrOpening() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.LIGHT) }; step(2500); vm.message = null; step(300)
    fun run(name: String, n: Int, ms: Long) = repeat(n) { step(ms); got += "$name intro=${vm.introStartedAt != null} t=${vm.buildT}" to front() }
    r.runOnUiThread { vm.playIntro() }; for (k in 0..80) { step(50); if (vm.buildT == 0L) break }; run("goes", 6, 80); run("builds", 12, 150); step(1500); run("done", 1, 100)
    board("ctrOpening", 3, 10); fun peak(p: ShortArray) = p.maxOf { kotlin.math.abs(it.toInt()) }
    File(out, "ctrOpening.txt").writeText("peak: build ${peak(CtrSounds.build(7))}, start-up ${peak(CtrSounds.boot())}") }
  /** A tap on a song: its actions, and LSDj opened from there. */
  fun songTap() { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()!!.first(); rom.copyTo(File(RuntimeEnvironment.getApplication().filesDir, "lsdj.gb"), overwrite = true)
    start("nosave" to true, "gbMode" to true); vm.message = null
    r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
    hit("Not saved yet"); snap("tapped"); hit("Open in LSDj Not saved yet"); for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
    Thread.sleep(3500); step(300); snap("opened"); r.runOnUiThread { vm.closeLsdj(false) }; step(300); board("songTap", 3, 2) }
  /** LSDj on each theme's own screen, as the console it runs as, then its settings open; and tapping a song. */
  fun lsdjLooks() { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()!!.first(); val app = RuntimeEnvironment.getApplication(); val log = StringBuilder()
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "SGB", "GBC", "GBA", "GBP", "CTR", null)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true)
      start("nosave" to true, "gbMode" to (look != null), "theme" to (look ?: "DMG")); hit("Later"); if (look == "SGB" || look == "GBP") { withBorders(); step(2500) }; vm.message = null
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
      r.runOnUiThread { vm.openLsdj() }; for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
      Thread.sleep(3500); step(300); snap("${look ?: "plain"}"); hit("Screen and sound"); Thread.sleep(300); step(300); if (look == "SGB" || look == "GBC" || look == null) snap("${look ?: "plain"} settings")
      log.append("$look color=${vm.lsdjMachine!!.color} lcd=${vm.lsdjLcd.label} border=${vm.lsdjBorder?.name} failed=${vm.lsdjMachine!!.failed}\n")
      if (look == "GBC") { r.runOnUiThread { vm.toggleLsdjColor() }; Thread.sleep(3500); step(300); snap("GBC as gray") ; r.runOnUiThread { vm.toggleLsdjColor() } }
      r.runOnUiThread { vm.closeLsdj(false) }; step(400); scen.close() }
    File(out, "lsdjLooks.txt").writeText(log.toString()); board("lsdjLooks", 2, 6) }
  /** Settings → Extras: hiding Songs and 3D, then deleting what they keep. */
  fun extras() { val app = RuntimeEnvironment.getApplication(); val p = app.getSharedPreferences("settings", 0); val log = StringBuilder()
    fun put() { File(app.filesDir, "songs").mkdirs(); for (n in listOf("ONE", "TWO")) File(app.filesDir, "songs/$n.lsdsng").writeBytes(LsdjSave.SongFile(n, 1, LsdjSave.empty(ByteArray(LsdjSave.SONG)).bytes.copyOf(LsdjSave.SONG)).bytes()); File(app.filesDir, "stereo").mkdirs(); File(app.filesDir, "stereo/HNI_0001.MPO").writeBytes(ByteArray(9)) }
    fun say(n: String) { log.append("$n: pages ${MenuPages.shown} ds ${MenuPages.stereo} 3d ${vm.has3d} files ${app.filesDir.walk().filter { it.isFile }.map { it.name }.filter { it.endsWith("sng") || it.endsWith("MPO") || it.startsWith("lsdj") }.toList()}\n") }
    for ((n, look) in listOf("gb" to "DMG", "plain" to null, "3ds" to "CTR")) { put(); File(app.filesDir, "lsdj.gb").writeBytes(ByteArray(64))
      p.edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).putBoolean("stereoOpen", true).commit()
      start("gbMode" to (look != null), "theme" to (look ?: "DMG")); hit("Later"); hit("Settings"); if (missed.lastOrNull() == "Settings") { hit("Menu"); hit("Settings") }; step(600); snap("$n settings")
      r.runOnUiThread { vm.openSettings("EXTRAS") }; step(1500); snap("$n extras"); say("$n start")
      if (n == "gb") { r.runOnUiThread { vm.turnSongs(false); vm.turnStereo(false) }; step(400); say("off"); r.runOnUiThread { vm.turnSongs(true); vm.turnStereo(true) }; step(400); say("on again") }
      hit("Delete data…", last = false); step(500); snap("$n delete songs"); hit("Delete"); repeat(10) { Thread.sleep(50); step(50) }; say("songs deleted")
      hit("Delete data…"); step(500); snap("$n delete 3d"); hit("Delete"); repeat(10) { Thread.sleep(50); step(50) }; say("3d deleted"); snap("$n after"); scen.close() }
    File(out, "extras.txt").writeText(log.toString()); board("extras", 3, 5) }
  /** The build-up's sound and the start-up's as WAVs. */
  fun ctrBuildSound() { fun wide(m: ShortArray) = ShortArray(m.size * 2) { m[it / 2] }
    val sgb = SoundFx().also { it.era = IntroStyle.SGB }; val gbc = SoundFx().also { it.era = IntroStyle.GBC }; val gba = SoundFx().also { it.era = IntroStyle.GBA }
    for ((n, pcm) in listOf("ctrBuild" to CtrSounds.build(1 + 6), "ctrBoot" to CtrSounds.boot(), "turnMosaic" to wide(sgb.turnPcm(true, 4, 620)), "turnFadeColor" to wide(gbc.turnPcm(false, 4, 440)), "turnFadeAdvance" to wide(gba.turnPcm(false, 16, 440)))) { val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(PlayerSounds.RATE).putInt(PlayerSounds.RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { b.putShort(it) }; File(out, "$n.wav").writeBytes(b.array()) } }
  /** The Camera page's 3D in every look (and not before a 3DS photo was opened), then its guide held upright and sideways both ways. */
  fun stereoCam() { val all = IntroStyle.entries.drop(1).map { it.name }.toSet(); val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0)
    for ((n, look) in listOf("locked" to "OFF", "gb" to "DMG", "plain" to null, "color" to "GBC", "player" to "GBP", "3ds" to "CTR")) {
      prefs.edit().putStringSet("unlocked", if (n == "locked") setOf("DMG") else all).commit()
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG")); hit("Later"); r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); if (n != "locked") hit("3D"); step(600); snap(n) }
    val pic = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); val p = android.graphics.Paint(); c.drawColor(0xFF6FA8DC.toInt()); p.color = 0xFF4E7D3A.toInt(); c.drawRect(0f, 0f, 190f, 640f, p); p.color = 0xFF8A5A3B.toInt(); c.drawRect(120f, 280f, 330f, 340f, p) }.asImageBitmap()
    for ((h, t) in listOf(PhoneFrames.Hold.UPRIGHT to false, PhoneFrames.Hold.UPRIGHT to true, PhoneFrames.Hold.RIGHT_UP to false, PhoneFrames.Hold.RIGHT_UP to true, PhoneFrames.Hold.LEFT_UP to true)) {
      r.runOnUiThread { act.setContent { androidx.compose.material3.MaterialTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
        Guide(slide = 0.6f, shown = 0.6f, height = 0.1f, roll = 1f).let { g -> StereoViewfinder(pic, g, 4f, t, 0, h, if (t) g.say else "Hold it level") } } } } }; step(400); snap("$h ${if (t) "shooting" else "ready"}") }
    board("stereoCam", 3, 5) }
  /** Opened 3D photos are copied into GBCam: after a new look for photos (as at every start) they're still there, once each, also with the opened file gone. */
  fun stereoKeep() { val app = RuntimeEnvironment.getApplication(); start(); hit("Later"); val log = StringBuilder()
    fun eye(dx: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt()); val p = android.graphics.Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or (i * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 18).toFloat(), p) } }
    val files = listOf(4, 9).mapIndexed { i, d -> File(app.cacheDir, "HNI_000${i + 1}.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0)), jpeg(eye(d)))) } }
    fun settle() { repeat(12) { Thread.sleep(50); step(48) } }
    fun say(n: String) { log.append("$n: ${vm.stereoFiles.map { it.name }}\n") }
    r.runOnUiThread { vm.openStereoFiles(files.map { android.net.Uri.fromFile(it) }) }; settle(); say("opened"); snap("opened")
    r.runOnUiThread { vm.openStereoFiles(files.map { android.net.Uri.fromFile(it) }) }; settle(); say("opened again")
    files.forEach { it.delete() }; r.runOnUiThread { vm.scanStereo() }; settle(); say("looked again, originals gone")
    r.runOnUiThread { vm.message = null; vm.wantPage = Page.STEREO }; step(1500); Thread.sleep(600); step(400); snap("page")
    r.runOnUiThread { vm.stereoOpen = vm.stereoFiles.first() }; repeat(30) { Thread.sleep(80); step(80) }; snap("still opens"); r.runOnUiThread { vm.stereoOpen = null }; step(300)
    r.runOnUiThread { vm.forgetStereo(vm.stereoPhotos.take(1)) }; settle(); r.runOnUiThread { vm.scanStereo() }; settle(); say("one deleted")
    File(out, "stereoKeep.txt").writeText(log.toString()); board("stereoKeep", 2, 4) }
  /** A made-up 3DS video (two eyes, a tone) in the 3D viewer: playing, paused, and its export menus, in three looks. */
  fun stereoVideo() { val app = RuntimeEnvironment.getApplication()
    fun eye(t: Int, dx: Int) = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF7FB2E0.toInt()); val p = android.graphics.Paint()
      p.color = 0xFF4E7D3A.toInt(); c.drawRect(0f, 170f, 480f, 240f, p)
      for (i in 0 until 12) { p.color = 0xFF000000.toInt() or (i * 0x5A3C71 and 0xFFFFFF); val x = (i * 41 + t * 6) % 460f; c.drawRect(x + dx * (i % 3), 40f + i * 10, x + dx * (i % 3) + 30, 70f + i * 10, p) } }
    val f = File(app.cacheDir, "HNI_0042.AVI")
    StereoVideo.AviWriter(f, 480, 240, 50_000).use { w -> val blocks = StereoVideo.ima(ShortArray(16_000 * 2) { (6000 * kotlin.math.sin(it * 2 * Math.PI * 440 / 16_000)).toInt().toShort() })
      for (t in 0 until 40) { val per = blocks.size / 40; for (k in t * per until (t + 1) * per) w.sound(blocks[k]); w.frame(jpeg(eye(t, 0)), jpeg(eye(t, 4))) } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(f))) }; repeat(20) { Thread.sleep(80); step(80) }; snap("tile $n")
      if (org.robolectric.shadows.ShadowDialog.getShownDialogs().none { it.isShowing }) hit("HNI_0042"); repeat(20) { Thread.sleep(80); step(80) }; snap("video $n")
      hit("Pause"); step(300); snap("paused $n")
      hit("Cross-eyed"); step(400); snap("cross-eyed $n"); hit("Dots"); hit("Point"); step(400); snap("dots + point $n")
      hit("3D glasses"); step(400); snap("glasses $n"); hit("TV side by side"); step(400); snap("tv side $n")
      hit("Point"); hit("Wiggle GIF"); step(300)
      // Each look closes its viewer: else the next look snaps this one's window again.
      r.runOnUiThread { vm.stereoOpen = null }; back(); step(800) }
    board("stereoVideo", 3, 8) }
  /** The "Make it 3D?" question for made-up pictures: side by side, red / cyan and every other column, found by how they look (plain names), its wiggle caught on both eyes. */
  fun importAsk() { val app = RuntimeEnvironment.getApplication(); val rnd = java.util.Random(4)
    val tex = IntArray(400 * 300) { i -> 60 + (i / 400 / 6 * 37 + i % 400 / 6 * 53) % 120 }; for (k in 0 until 900) { val x = rnd.nextInt(396); val y = rnd.nextInt(296); val v = 40 + rnd.nextInt(200); for (dy in 0 until 4) for (dx in 0 until 4) tex[(y + dy) * 400 + x + dx] = v }
    fun grey(dx: Int, w: Int, h: Int) = IntArray(w * h) { i -> val v = tex[(i / w) % 300 * 400 + ((i % w) + dx).coerceIn(0, 399)]; 0xFF000000.toInt() or (v * 0x010101) }
    fun eye(dx: Int, w: Int, h: Int) = Bitmap.createBitmap(grey(dx, w, h), w, h, Bitmap.Config.ARGB_8888)
    fun png(b: Bitmap) = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    val sbs = Bitmap.createBitmap(640, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawBitmap(eye(0, 320, 240), 0f, 0f, null); c.drawBitmap(eye(6, 320, 240), 320f, 0f, null) }
    val l = grey(0, 400, 300); val rr = grey(6, 400, 300)
    val ana = Bitmap.createBitmap(Stereo.anaglyph(l, rr), 400, 300, Bitmap.Config.ARGB_8888)
    val cols = Bitmap.createBitmap(IntArray(400 * 300) { i -> if (i % 2 == 0) l[i] else rr[i] }, 400, 300, Bitmap.Config.ARGB_8888)
    val files = listOf("one.jpg" to jpeg(sbs), "two.png" to png(ana), "three.png" to png(cols)).map { (n, d) -> File(app.cacheDir, n).apply { writeBytes(d) } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      for (fl in files) { r.runOnUiThread { vm.openShared(listOf(android.net.Uri.fromFile(fl))) }; repeat(10) { Thread.sleep(60); step(60) }
        snap("${fl.name} $n"); r.runOnUiThread { vm.importAsk = null }; step(400) } }
    board("importAsk", 3, 3) }
  /** SD card photos coming in with the read's load-in effect (Pixels, Fly in, Fade), on the Cartridge page, in GB and 3DS looks. */
  fun cardLoad() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt() + k * 0x203010); val p = Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or ((i + k) * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 16).toFloat(), p) } }
    val files = (1..6).map { k -> File(app.cacheDir, "HNI_010$k.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(5, k)))) } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look, fx) in listOf(Triple("gb pixels", "DMG", "PIXELS"), Triple("gb fly", "DMG", "FLY"), Triple("3ds fade", "CTR", "FADE"))) {
      start("gbMode" to true, "intro" to look, "theme" to look, "stereoOpen" to true, "loadEffect" to LoadEffect.valueOf(fx).ordinal); hit("Later")
      app.filesDir.resolve("card").deleteRecursively()
      r.runOnUiThread { vm.sdOpen = true; vm.wantPage = Page.ALBUM }; step(1500)
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.readCardPhotos(files.map { StereoFile(it.name, android.net.Uri.fromFile(it), it.lastModified(), size = it.length()) }) } }
      var at = 0; for (t in listOf(100, 250, 450)) { while (at < t) { Thread.sleep(15); step(25); at += 25 }; Thread.sleep(120); got += "$n $t" to front() }
      repeat(40) { Thread.sleep(40); step(60) }; snap("$n in"); r.runOnUiThread { vm.sdOpen = false } }
    board("cardLoad", 3, 4) }
  /** The SD card's bin: a deleted card photo kept in GBCam (as a delete leaves it), shown marked with Show deleted photos, open with Recover; then the Delete question for a card photo. */
  fun cardBin() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt() + k * 0x203010); val p = Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or ((i + k) * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 16).toFloat(), p) } }
    val files = (1..4).map { k -> File(app.cacheDir, "HNI_020$k.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(5, k)))) } }
    val setCard = CamViewModel::class.java.getDeclaredMethod("setCardStereo", List::class.java).apply { isAccessible = true }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      // One deleted an hour ago (between the card's own in age), as deleteCardStereo leaves it.
      val bin = app.filesDir.resolve("card-bin").apply { deleteRecursively() }
      val at = System.currentTimeMillis() - 3_600_000L; val data = Stereo.mpo(jpeg(eye(0, 9)), jpeg(eye(5, 9)))
      bin.resolve("$at-HNI_0205.MPO").apply { mkdirs(); resolve("0").writeBytes(data)
        resolve("meta.txt").writeText("HNI_0205.MPO\tcontent://example/HNI_0205.MPO\t${files[1].lastModified() + 1}\t${data.size}\t0\t$at\nDCIM/100NIN03\tHNI_0205.MPO") }
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true, "showDeleted" to true); hit("Later")
      r.runOnUiThread { vm.sdOpen = true; vm.wantPage = Page.ALBUM }; step(1500)
      r.runOnUiThread { setCard.invoke(vm, files.map { StereoFile(it.name, android.net.Uri.fromFile(it), it.lastModified(), size = it.length()) }) }
      repeat(20) { Thread.sleep(50); step(60) }; snap("card bin $n")
      hit("HNI_0205"); repeat(30) { Thread.sleep(60); step(80) }; snap("binned open $n"); back(); step(800)
      hit("HNI_0202", long = true); step(300); hit("Delete"); step(500); snap("delete asks $n"); hit("Cancel"); step(400) }
    // With the bin on Instant: the careful question, Cancel the big button.
    for ((n, look) in listOf("instant plain" to null, "instant gb" to "DMG", "instant 3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true, "binHours" to 0); hit("Later")
      r.runOnUiThread { vm.sdOpen = true; vm.wantPage = Page.ALBUM }; step(1500)
      r.runOnUiThread { setCard.invoke(vm, files.map { StereoFile(it.name, android.net.Uri.fromFile(it), it.lastModified(), size = it.length()) }) }
      repeat(10) { Thread.sleep(50); step(60) }; hit("HNI_0202", long = true); step(300); hit("Delete"); step(500); snap("delete asks $n"); back(); step(400) }
    board("cardBin", 3, 4) }
  /** The SD card opened on the Cartridge page (one photo there already kept), picking on it, then 3D photos in the Library and one open, in three looks. */
  fun sdCard() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt() + k * 0x203010); val p = android.graphics.Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or ((i + k) * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 18).toFloat(), p) } }
    val files = (1..4).map { k -> File(app.cacheDir, "HNI_000$k.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(5, k)))) } }
    val setCard = CamViewModel::class.java.getDeclaredMethod("setCardStereo", List::class.java).apply { isAccessible = true }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(files[0]))) }; repeat(12) { Thread.sleep(50); step(48) }; r.runOnUiThread { vm.stereoOpen = null; vm.message = null }
      r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(1500); snap("cartridge $n")
      r.runOnUiThread { vm.sdOpen = true; vm.wantPage = Page.ALBUM }; step(1500)
      val setGames = CamViewModel::class.java.getDeclaredMethod("setCardGames", List::class.java).apply { isAccessible = true }
      r.runOnUiThread { setCard.invoke(vm, files.map { StereoFile(it.name, android.net.Uri.fromFile(it), it.lastModified(), size = it.length()) }); setGames.invoke(vm, List(12) { android.net.Uri.parse("content://example/game$it.gb") }) }; Thread.sleep(600); step(800); snap("card $n")
      hit("HNI_0002", long = true); hit("HNI_0003"); step(300); snap("card picked $n")
      hit("Cancel"); r.runOnUiThread { vm.wantPage = Page.STEREO }; Thread.sleep(600); step(1500); snap("library $n")
      hit("HNI_0001"); repeat(30) { Thread.sleep(80); step(80) }; snap("viewer $n"); r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(800) }
    board("sdCard", 3, 5) }
  fun stereo() { val mpos = File(out, "../3ds").listFiles { f -> f.name.endsWith(".MPO", true) }!!.sorted()
    for (f in mpos) { val (lj, rj) = Stereo.split(f.readBytes())!!
      val l = android.graphics.BitmapFactory.decodeByteArray(lj, 0, lj.size); val rr = android.graphics.BitmapFactory.decodeByteArray(rj, 0, rj.size)
      val t0 = System.currentTimeMillis(); val (dx, dy) = Stereo.align(luma(l), luma(rr), l.width, l.height)
      println("STEREO ${f.name} ${l.width}x${l.height} shift $dx,$dy in ${System.currentTimeMillis() - t0} ms")
      val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
      val a = Bitmap.createBitmap(l, x0, y0, cw, ch); val b = Bitmap.createBitmap(rr, x0 + dx, y0 + dy, cw, ch)
      File(out, "stereo-${f.nameWithoutExtension}.gif").writeBytes(Merge.gif(2, cw, ch, 140) { k -> IntArray(cw * ch).also { (if (k == 0) a else b).getPixels(it, 0, cw, 0, 0, cw, ch) } })
      File(out, "stereo-${f.nameWithoutExtension}-sbs.jpg").writeBytes(jpeg(sideBySide(l, rr)))
      File(out, "stereo-${f.nameWithoutExtension}-ana.jpg").writeBytes(jpeg(anaglyph(a, b))) }
    for (gb in listOf(true, false)) { start("gbMode" to gb); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(mpos.map { android.net.Uri.fromFile(it) }) }; step(1500); snap("page $gb")
      r.runOnUiThread { vm.stereoOpen = vm.stereoFiles.first() }; Thread.sleep(1500); step(800); snap("dialog $gb")
      hit("Game Boy"); Thread.sleep(800); step(600); snap("game boy $gb"); back(); step(300) }
    board("stereo", 3, 3) }
  fun songs() { for (gb in listOf(true, false)) { start("gbMode" to gb, "songsUnlocked" to true); hit("Later")
      var sav = LsdjSave.empty(ByteArray(LsdjSave.SONG).also { for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { it[m] = 'r'.code.toByte(); it[m + 1] = 'b'.code.toByte() } })
      listOf("FIRST", "SUNRISE", "BOSSFITE").forEachIndexed { i, n -> val song = sav.working().song.copyOf(); val rnd = java.util.Random(i.toLong()); repeat(6000 + 4000 * i) { song[rnd.nextInt(0x1E00)] = rnd.nextInt(256).toByte() }
        sav = sav.with(LsdjSave.SongFile(n, i * 7, song))!!.first }
      r.runOnUiThread { vm.openSongsFile(android.net.Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500); snap("songs $gb")
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("More 01  FIRST")).onFirst().performClick(); step(500); snap("menu $gb")
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Delete 01  FIRST")).onLast().performClick(); step(800); snap("delete $gb"); back(); step(300)
      // Kept in GBCam: all of them, then one put back.
      r.runOnUiThread { vm.keepSongs(vm.lsdj!!.songs.map { vm.lsdj!!.file(it.slot) }) }; for (k in 1..30) { Thread.sleep(100); step(100); if (vm.keptSongs.size == 3) break }; vm.message = null; step(300)
      r.runOnUiThread { vm.deleteSong(0) }; Thread.sleep(400); step(600); vm.message = null
      r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast().performScrollToKey("keptLabel"); step(800); snap("kept $gb")
      r.runOnUiThread { vm.putBack(vm.keptSongs.first { it.song.name == "FIRST" }) }; Thread.sleep(400); step(600); println("KEPT ${vm.keptSongs.map { it.file.name }} slots ${vm.lsdj!!.songs.map { it.name }} msg ${vm.message}")
      vm.keptSongs.forEach { it.file.delete() }; back() }
    board("songs", 3, 6) }
  /**
   * LSDj songs to audio, with the owner's own ROM and songs (lsdj.gb and prj/ next to the output folder, never in the
   * repo): each played as the working song, written as lsdj_<file>.wav.
   */
  /** LSDj in GBCam: opened on the save, a few keys, then leaving with a change (the question), in each look. */
  fun lsdjEditor() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (rom.exists().not() || files.isNullOrEmpty()) { println("EDIT none"); return }
    val app = RuntimeEnvironment.getApplication()
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("gb", "plain", "player")) { val gb = look != "plain"; rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      if (look == "player") { r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(2500); vm.message = null }
      val sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song)
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.runOnUiThread { vm.openLsdj() }; for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
      val m = vm.lsdjMachine!!; Thread.sleep(2500); step(100); snap("song $look")
      fun key(b: Int) { m.press(b); Thread.sleep(150); m.press(0); Thread.sleep(250); step(50) }
      key(0x14); key(0x14); snap("phrase $look"); key(0x80); key(0x11); key(0x11); Thread.sleep(300); step(100); snap("edited $look")
      println("EDIT changed=${vm.lsdjChanged()} failed=${m.failed} frames=${m.frames}")
      val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }; r.runOnUiThread { (d as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
      step(600); snap("ask $look")
      r.runOnUiThread { vm.closeLsdj(false) }; step(400) }
    board("lsdjEditor", 4, 12) }
  /** Songs stays hidden until the LSDj game file is opened; then a new song in LSDj (its own test skipped), quick taps, and what it says when closed in the background. */
  fun lsdjNew() { val rom = File(out, "../lsdj.gb"); if (!rom.exists()) { println("no lsdj.gb"); return }
    val app = RuntimeEnvironment.getApplication(); start(); hit("Later"); val log = StringBuilder()
    fun until(what: String, ms: Long = 40000, ok: () -> Boolean) { val t0 = System.currentTimeMillis(); while (!ok() && System.currentTimeMillis() - t0 < ms) { Thread.sleep(50); step(48) }; log.append("$what ${ok()} after ${System.currentTimeMillis() - t0} ms\n") }
    val sav = File(app.cacheDir, "x.sav").apply { writeBytes(LsdjSave.empty(ByteArray(LsdjSave.SONG)).bytes) }
    r.runOnUiThread { vm.openSaveFile(Uri.fromFile(sav)) }; step(1200); log.append("save only: page shown ${MenuPages.songs}, says ${vm.message}\n"); snap("save opened")
    r.runOnUiThread { vm.openSaveFile(Uri.fromFile(rom)) }; until("unlocked") { MenuPages.songs }; step(1500); snap("game file opened")
    r.runOnUiThread { vm.openLsdj() }; until("new song, first time") { vm.lsdjMachine != null }
    log.append("kept ${app.filesDir.list()!!.toList()}\n"); val m = vm.lsdjMachine!!; Thread.sleep(1500); step(100); snap("new song")
    fun tap(b: Int) { m.press(b); m.press(0) }
    val f0 = m.frames; val t0 = System.currentTimeMillis(); tap(Pad.A); Thread.sleep(200); m.press(Pad.SELECT); m.press(Pad.SELECT or Pad.RIGHT); m.press(0); Thread.sleep(300); tap(Pad.A); Thread.sleep(200); m.press(Pad.SELECT); m.press(Pad.SELECT or Pad.RIGHT); m.press(0); Thread.sleep(300)
    repeat(4) { tap(Pad.A); tap(Pad.DOWN) }; Thread.sleep(600); step(100); snap("4 quick notes"); log.append("frames ${m.frames - f0} in ${System.currentTimeMillis() - t0} ms, failed ${m.failed}\n")
    log.append("changed ${vm.lsdjChanged()}\n"); r.runOnUiThread { vm.closeLsdj(false) }; step(400)
    File(out, "lsdjNew$tag.txt").writeText(log.toString()); board("lsdjNew", 3, 4) }
  /** LSDj's own screens drawn by MiniGb (owner's lsdj.gb next to the output folder): boot, then each screen by its keys. */
  fun lsdjScreen() {
    val f = File(out, "../lsdj.gb"); if (!f.exists()) { println("no lsdj.gb"); return }
    val romBytes = f.readBytes(); val h = SgbBorder.Header(romBytes)
    val p = LsdjPlayer(romBytes.size / 0x4000, h.type) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val sf = File(out, "../prj").listFiles()?.sortedBy { it.name }?.first() ?: return
    val gb = MiniGb(romBytes.size / 0x4000, h.type) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    gb.apu = GbApu(p.rate); gb.draws = true
    LsdjSave.empty(LsdjSave.readFile(sf.readBytes()).song).bytes.copyInto(gb.saveRam)
    val shots = ArrayList<Pair<String, IntArray>>()
    fun shot(n: String) { val shade = intArrayOf(0xFFE0F0D0.toInt(), 0xFF88C070.toInt(), 0xFF346856.toInt(), 0xFF081820.toInt()); shots += n to IntArray(160 * 144) { shade[gb.screen[it].toInt()] } }
    p.run(gb, 3.0); shot("boot")
    run { p.press(gb, 8); repeat(3) { val t0 = System.nanoTime(); p.run(gb, 10.0); gb.apu!!.drain(); println("SPEED 10 s of Game Boy (playing, drawn) in ${(System.nanoTime() - t0) / 1_000_000} ms") }; p.press(gb, 8) }
    fun key(b: Int, n: String) { p.press(gb, b); p.run(gb, 0.3); gb.apu!!.drain(); shot(n) }
    val R = 0x10; val L = 0x20; val U = 0x40; val D = 0x80; val A = 1; val B = 2; val SEL = 4; val ST = 8
    key(SEL or R, "chain"); key(SEL or R, "phrase"); key(SEL or R, "instr"); key(SEL or D, "table"); key(SEL or U, "back")
    key(SEL or L, "phrase2"); key(D, "down"); key(A or R, "edit")
    val cols = 4; val rows = (shots.size + cols - 1) / cols
    val sheet = Bitmap.createBitmap(cols * 170, rows * 154, Bitmap.Config.ARGB_8888); sheet.eraseColor(0xFF666666.toInt())
    shots.forEachIndexed { i, (n, px) -> sheet.setPixels(px, 0, 160, (i % cols) * 170 + 5, (i / cols) * 154 + 5, 160, 144); println("SHOT $i $n") }
    File(out, "lsdjScreen.png").outputStream().use { Bitmap.createScaledBitmap(sheet, sheet.width * 3, sheet.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
  fun lsdjRender() {
    val f = File(out, "../lsdj.gb"); if (!f.exists()) { println("no lsdj.gb"); return }
    val romBytes = f.readBytes(); val h = SgbBorder.Header(romBytes)
    val p = LsdjPlayer(romBytes.size / 0x4000, h.type) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val fresh = LsdjSave.empty().bytes
    // Real songs (.lsdsng / .lsdprj next to the output folder, in prj/), each as the working song.
    File(out, "../prj").listFiles()?.sortedBy { it.name }?.forEach { sf ->
      val song = runCatching { LsdjSave.readFile(sf.readBytes()) }.getOrElse { e -> println("${sf.name}: ${e.message}"); return@forEach }
      println("${sf.name}: ${song.name} v${song.version}")
      val sav = fresh.copyOf(); song.song.copyInto(sav, 0)
      val t0 = System.nanoTime()
      val pc = p.render(sav, maxSeconds = 45)
      println("  ${pc.size / 2 / p.rate} s audio in ${(System.nanoTime() - t0) / 1_000_000} ms, peak ${pc.maxOfOrNull { kotlin.math.abs(it.toInt()) }}")
      File(out, "lsdj_${sf.nameWithoutExtension}.wav").writeBytes(GbApu.wav(pc, p.rate))
      val t1 = System.nanoTime(); val once = p.render(sav, maxSeconds = 300, onePass = true)
      println("  one pass: ${once.size / 2.0 / p.rate} s in ${(System.nanoTime() - t1) / 1_000_000} ms")
      File(out, "lsdj_${sf.nameWithoutExtension}_once.wav").writeBytes(GbApu.wav(once, p.rate))
      val hum = ArrayList<Short>(); p.stream(sav, maxSeconds = 20, hum = { true }) { c, _ -> c.forEach { hum += it } }
      File(out, "lsdj_${sf.nameWithoutExtension}_hum.wav").writeBytes(GbApu.wav(hum.toShortArray(), p.rate))
    }
  }
  /** The same song as a Game Boy and as a Color: the pitch must match (lsdj.gb and prj/ next to the output folder). */
  fun lsdjPitch() {
    val f = File(out, "../lsdj.gb"); if (!f.exists()) { println("no lsdj.gb"); return }
    val romBytes = f.readBytes(); val h = SgbBorder.Header(romBytes)
    val sf = File(out, "../prj").listFiles()?.minByOrNull { it.name } ?: return
    val song = LsdjSave.readFile(sf.readBytes()); val sav = LsdjSave.empty().bytes.copyOf(); song.song.copyInto(sav, 0)
    for (c in listOf(false, true)) {
      val p = LsdjPlayer(romBytes.size / 0x4000, h.type, color = c) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
      val pc = p.render(sav, maxSeconds = 15)
      File(out, "pitch_${if (c) "color" else "dmg"}.wav").writeBytes(GbApu.wav(pc, p.rate))
    }
  }
  fun epson() = vm.addPrinter(SavedPrinter(PrinterModel.EPSON, "Receipt printer", "192.0.2.10", 9100, PrinterModel.EPSON.media.first().id))
  fun settings() { start("phoneCamera" to true); hit("Later"); toPage("SETTINGS"); for (n in listOf("Look", "Sound & feel", "Effects", "Palettes", "Cartridge", "Updates & about")) { hit(n); snap(n); back() }; board("settings", 3, 6) }
  fun popups() { start(); hit("Later"); epson(); step(200); hit(photos[0].title, last = false); snap("viewer"); hit("Frame"); snap("frames"); hit("My border"); hit("Edit border"); snap("border"); back(); hit("Palette"); snap("palettes")
    hit("Print"); Thread.sleep(500); snap("print"); back(); back(); back()
    hit("Save all"); snap("save all"); back(); for (i in 0..2) if (i == 0) hit(photos[i].title, false, true) else hit(photos[i].title, false); snap("selected"); hit("Combine colors"); snap("combine"); back()
    hit("Delete"); snap("delete"); back(); hit("Merge…"); snap("merge"); hit("Animation"); snap("animation"); back(); back(); hit("Share all"); snap("share"); board("popups", 3, 6) }
  fun more() { start("phoneCamera" to true); vm.addToLibrary(photos.take(4)); step(3000); toPage("SETTINGS"); hit("Cartridge"); hit("Erase all save data…"); snap("erase"); back(); hit("Restore a backup…"); snap("write"); back()
    toPage("Camera"); hit("Phone camera"); snap("phone camera"); toPage("Library"); step(3000); hit("From printer…"); snap("from printer"); back(); hit(vm.libraryPhotos[0].title, false); snap("library viewer"); hit("More"); snap("more"); back(); back()
    hit(vm.libraryPhotos[1].title, false, true); snap("library selected"); board("more", 3, 6) }
  /** A backup being written: its photos hop into the port. */
  fun restore() { start(); val w = kotlinx.coroutines.CompletableDeferred<Boolean>(); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(3).mapIndexed { i, p -> CameraSave.Photo(CameraSave.RESTORE_BASE + i, -1, p.width, p.height, p.pixels, false, false) }, move = false, toCart = true, result = w) }
    sheet("restore", 24, 100) }
  fun send(n: Int, name: String) { start(); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(9), move = false, count = n) }; sheet(name, 32, 90) }
  fun sendFew() = send(4, "sendFew")
  fun sendBox() = send(14, "sendBox")
  fun sendSack() = send(30, "sendSack")
  fun unpack() { start(); vm.addToLibrary(photos.take(5)); step(3000); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); sheet("unpack", 32, 90) }
  /** The page and an open pop-up over it, as on screen. */
  fun both(): Bitmap { val b = frame().copy(Bitmap.Config.ARGB_8888, true); org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }?.window?.decorView?.let { d -> if (d.width > 0) android.graphics.Canvas(b).let { c -> c.drawColor(0x60000000); d.draw(c) } }; return b }
  /** The Library's own bar and questions. */
  fun libpops() { start(); hit("Later"); vm.addToLibrary(photos.take(4)); step(3000); toPage("Library"); step(5000); snap("library"); val t = vm.libraryPhotos.map { it.title }; hit(t[0], false, true); hit(t[1], false); hit(t[2], false); snap("selected")
    hit("Print"); snap("no printer"); back(); hit("Put on cartridge"); snap("put"); back(); hit("Delete"); snap("deleted"); toPage("Library"); hit(vm.libraryPhotos[0].title, false); snap("viewer"); board("libpops", 3, 6) }
  fun popupsPlain() { start("gbMode" to false); hit("Later"); epson(); step(200); hit(photos[0].title, last = false); snap("viewer"); hit("Frame: No frame"); snap("frames"); hit("My border"); hit("Edit border"); snap("border"); back(); hit("Print"); Thread.sleep(500); snap("print"); back(); back()
    hit("Save all"); snap("save all"); back(); hit(photos[0].title, false, true); hit(photos[1].title, false); hit(photos[2].title, false); snap("selected"); hit("Combine colors"); snap("combine"); back(); hit("Delete"); snap("delete"); back(); hit("Merge…"); snap("merge"); back(); board("popupsPlain", 3, 5) }
  /** Opening a photo out of its tile, and closing it. */
  fun open() { start(); hit("Later"); r.mainClock.autoAdvance = false
    r.onAllNodes(hasClickAction() and hasContentDescription(photos[4].title)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    for (i in 0 until 10) { step(33); got += "$i" to both() }; step(600); Thread.sleep(300); step(100); got += "open" to both()
    val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }; r.runOnUiThread { (d as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
    for (i in 0 until 9) { step(33); got += "c$i" to both() }; board("open", 5, 10) }
  /** The viewer opening from a tile with a Super Game Boy border on: the photo grows, the border unfolds round it. */
  fun growBorder() { withBorders(); r.mainClock.autoAdvance = false
    r.onAllNodes(hasClickAction() and hasContentDescription(photos[4].title)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    for (i in 0 until 14) { step(40); got += "$i" to both() }; step(600); Thread.sleep(300); step(100); got += "open" to both(); board("growBorder", 5, 15) }
  /** Photos from the library into an opened backup. */
  fun toFile() { start(); hit("Later"); vm.addToLibrary(photos.take(5)); step(3000); toPage("Library"); step(6000); vm.message = null
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(vm.libraryPhotos.take(3), move = false, toFile = true) }; sheet("toFile", 32, 90) }
  /** Every action for real on an opened backup: which animation plays, what it says, and what's in the file after. */
  fun actions() {
    start(); hit("Later"); val log = StringBuilder(); val file = File(RuntimeEnvironment.getApplication().cacheDir, "demo.sav")
    fun act(name: String, ms: Long = 4000, what: () -> Unit) {
      vm.message = null; vm.undoOffer = null; val seen = LinkedHashSet<String>(); what(); var t = 0L
      while (t < ms) { step(48); t += 48
        vm.sending?.let { seen += (if (it.toCart) "fly to port" else if (it.toFile) "fly to Cartridge" else "fly to Library") + " x" + it.photos.size + "/" + it.count }
        vm.combining?.let { seen += "combine" }; vm.splitting?.let { seen += "split" }; vm.wiping?.let { seen += "wipe" }
        vm.saving?.let { seen += "save " + it.kind + " x" + it.photos.size }
        if (vm.reviving.isNotEmpty()) seen += "return " + vm.reviving; if (vm.exploding.isNotEmpty()) seen += (if (vm.stamping) "stamp " else "explode ") + vm.exploding
        (vm.message ?: vm.undoOffer)?.let { seen += "“$it”" }
        if (vm.arrivalPlaying.isNotEmpty()) seen += "arrive x" + vm.arrivalPlaying.size; if (vm.menuPeek) seen += "menu:" + vm.landPage }
      val disk = CameraSave(file.readBytes()).photos.count { !it.deleted && !it.empty }
      log.append(name.padEnd(34) + seen.joinToString(" > ").ifEmpty { "-" } + " | " + (vm.message ?: vm.undoOffer) + " | shown " + (vm.save?.activeCount) + " file " + disk + " lib " + vm.library.count { it.binnedAt == null } + "\n"); File(out, "actions.txt").writeText(log.toString()) }
    act("keep 1") { vm.addToLibrary(photos.take(1)) }
    act("keep same again") { vm.addToLibrary(photos.take(1)) }
    act("keep 4 (1 there already)") { vm.addToLibrary(photos.take(4)) }
    act("bin 1 of library") { vm.removeFromLibrary(vm.libraryPhotos.take(1)) }
    act("keep all (1 in bin)") { vm.addToLibrary(photos) }
    act("put 1, no info block") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    act("delete 2") { vm.deletePhotos(photos.take(2)) }
    act("undo") { vm.undoDelete() }
    act("delete 3") { vm.deletePhotos(photos.take(3)) }
    vm.toggleShowDeleted(); step(200)
    act("recover 1") { vm.recoverPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)) }
    act("delete 1 forever") { vm.forgetPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)) }
    // A save the Game Boy wrote itself has its mark in every slot.
    file.writeBytes(file.readBytes().also { b -> for (s in 0 until 30) for (o in listOf(0xF55, 0xF55 + 0x5C)) "Magic".toByteArray().copyInto(b, 0x2000 + s * 0x1000 + o) })
    vm.openSaveFile(Uri.fromFile(file)); step(1500)
    act("put 1") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    act("put 3") { vm.putOnCamera(vm.libraryPhotos.take(3)) }
    act("save 1") { vm.savePhoto(photos[0]) }
    act("save original") { vm.saveOriginal(photos[0]) }
    act("save all") { vm.saveAll(photos) }
    act("save all again") { vm.saveAll(photos) }
    act("back up") { vm.exportSav() }
    val f = CamViewModel::class.java.getDeclaredMethod("setLostLeft", List::class.java).also { it.isAccessible = true }
    fun lose(n: Int) = f.invoke(vm, (0 until n).map { i -> CameraSave.Photo(CameraSave.LOST_BASE + i, -1, 128, 112, shot(20 + i), deleted = false, empty = false, label = "Overwritten $i") to 1 })
    lose(2); step(300)
    act("put back 1 overwritten") { vm.putBack(vm.lost.take(1)) }
    act("remove 1 overwritten") { vm.forgetLost(vm.lost.take(1)) }
    var k = 40; while (vm.save!!.activeCount < 30) { val n = minOf(5, 30 - vm.save!!.activeCount); lose(5); f.invoke(vm, (0 until n).map { i -> CameraSave.Photo(CameraSave.LOST_BASE + i, -1, 128, 112, shot(k + i).also { it[0] = (k % 4).toByte(); it[1] = (k / 4 % 4).toByte(); it[2] = i.toByte().rem(4).toByte(); it[3] = (i / 4).toByte() }, deleted = false, empty = false) to 1 }); k += 5; val had = vm.save!!.activeCount; vm.putBack(vm.lost); step(2500); if (vm.save!!.activeCount == had) { log.append("stuck: " + vm.message + "\n"); break } }
    act("put 1 when full") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    lose(1); step(100)
    act("put back when full") { vm.putBack(vm.lost) }
    toPage("Library"); step(4000)
    act("on Library: keep new", 6000) { vm.addToLibrary(vm.save!!.photos.filter { !it.empty && !it.deleted }.takeLast(12)) }
    act("on Library: put 1 when full") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    act("on Library: bin 2") { vm.removeFromLibrary(vm.libraryPhotos.filter { !it.deleted }.take(2)) }
    act("on Library: undo") { vm.undoDelete() }
    act("on Library: bin 1") { vm.removeFromLibrary(vm.libraryPhotos.filter { !it.deleted }.take(1)) }
    act("on Library: delete forever") { vm.forgetPhotos(vm.libraryPhotos.filter { it.deleted }.take(1)) }
  }
  fun printing(n: Int, name: String) { start(); hit("Later"); vm.previewPrint(); step(16)
    val f = CamViewModel::class.java.getDeclaredMethod("setPrinting", Printing::class.java).also { it.isAccessible = true }; f.invoke(vm, Printing(photos.take(n))); sheet(name, 24, if (n == 1) 66 else 120) }
  fun print1() = printing(1, "print1")
  fun print3() = printing(3, "print3")
  /** The envelope up close: open, filling, shaken. */
  fun envelope() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; sheet("envelope", 24, 60) }
  fun gulp() { start("bundleLook" to 1); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; sheet("gulp", 24, 90) }
  /** The flap up close, 24 ms a frame: [from] ms in. */
  fun flap(name: String, from: Long, n: Int = 24) { step(from); var o: Bitmap? = null; lateinit var c: android.graphics.Canvas
    for (i in 0 until n) { val f = frame(); val x = f.width / 4; val w = f.width / 2; val h = f.width * 6 / 10
      if (o == null) { o = Bitmap.createBitmap(8 * (w / 2 + 6), (n / 8) * (h / 2 + 6), Bitmap.Config.ARGB_8888); c = android.graphics.Canvas(o) }
      c.drawBitmap(Bitmap.createScaledBitmap(Bitmap.createBitmap(f, x, 0, w, h), w / 2, h / 2, true), ((i % 8) * (w / 2 + 6)).toFloat(), ((i / 8) * (h / 2 + 6)).toFloat(), null); step(24) }
    File(out, name + tag + ".png").outputStream().use { o!!.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun flapShut() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; flap("flapShut", 820) }
fun flapOpen() { start(); hit("Later"); vm.addToLibrary(photos.take(5)); step(3000); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); var t = 0; while (vm.arrivalPlaying.isEmpty() && t++ < 200) step(16); flap("flapOpen", 480, 32) }
  /** Every bundle by how much is in it: shut, and open with the photos in. */
  fun stuffed() { start(); val pal = vm.palette; val shades = List(4) { androidx.compose.ui.graphics.Color(pal.argb(it)) }
    val pics = photos.take(9).map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() }
    val counts = listOf(2, 4, 7, 10, 11, 15, 20, 21, 25, 30); val cw = 640; val ch = 800; val b = Bitmap.createBitmap(5 * cw, 4 * ch, Bitmap.Config.ARGB_8888); android.graphics.Canvas(b).drawColor(0xFFF0F0F0.toInt())
    val cell = 4f; val photo = androidx.compose.ui.geometry.Size(320f, 280f)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(android.graphics.Canvas(b)), androidx.compose.ui.geometry.Size(b.width + 0f, b.height + 0f)) {
      counts.forEachIndexed { i, n -> for (o in 0..1) { val k = Bundle.of(n); val w = round(photo.width * k.wide / cell) * cell; val h = round(photo.height * k.high / cell) * cell
        val at = androidx.compose.ui.geometry.Offset(round((i % 5 * cw + (cw - w) / 2) / cell) * cell, ((i / 5 * 2 + o) * ch + 176f)); val m = min(n, 9)
        drawBundle(k, shades, at, w, h, cell, open = o.toFloat(), down = false, full = Bundle.stuffed(n)) { if (o == 1) for (q in m - 1 downTo 0) drawPhoto(pics[q], androidx.compose.ui.geometry.Offset(at.x + w / 2 + fan(q, m, 320f), at.y + 140 - peek(q, m, 280f)), photo, cell, shades[3]) } } } }
    File(out, "stuffed$tag.png").outputStream().use { Bitmap.createScaledBitmap(b, b.width * 5 / 8, b.height * 5 / 8, true).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun unpackMany() { start(); hit("Later"); vm.addToLibrary((0 until 26).map { i -> CameraSave.Photo(200 + i, -1, 128, 112, shot(i).also { it[0] = (i % 4).toByte(); it[1] = (i / 4 % 4).toByte(); it[2] = (i / 16).toByte() }, deleted = false, empty = false, label = "Made up $i") })
    step(4200); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); var t = 0; while (vm.arrivalPlaying.isEmpty() && t++ < 200) step(16); sheet("unpackMany", 32, 90) }
  fun mailOpen() { start(); hit("Later"); vm.addToLibrary(fresh(24)); step(4200); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); var t = 0; while (vm.arrivalPlaying.isEmpty() && t++ < 200) step(16); flap("mailOpen", 480, 24) }
  fun gulpTurn() { start("bundleLook" to 1); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; flap("gulpTurn", 1240, 24) }
  /** The tall mailer folding shut, close up. */
  fun mailShut() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend((0 until 25).map { photos[it % photos.size] }, move = false) }; flap("mailShut", 820) }
  /** [what] started, then interrupted in every way at every moment: anything still hanging [settle] ms later is a bug. */
  fun interrupted(name: String, moments: List<Long>, library: Boolean = false, prepare: () -> Unit = {}, what: () -> Unit) {
    start("phoneCamera" to true); hit("Later"); val log = StringBuilder(); var n = 0
    val ways = linkedMapOf<String, () -> Unit>("nothing" to { }, "back" to { back() }, "Library" to { toPage("Library") }, "Cartridge" to { toPage("Cartridge") }, "Camera" to { toPage("Camera") }, "Settings" to { toPage("Settings") },
      "menu" to { hit("MENU", last = false); step(300); back() }, "again" to { what() }, "plain look" to { vm.toggleGbMode(); step(400); vm.toggleGbMode() },
      "recreate" to { scen.recreate(); scen.onActivity { act = it } }, "away" to { scen.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); step(3000); scen.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED) })
    for ((w, f) in ways) for (at in moments) { missed.clear()
      try { if (!vm.gbMode) vm.toggleGbMode(); home(); toPage(if (library) "Library" else "Cartridge"); missed.clear(); prepare(); step(200); vm.message = null; vm.undoOffer = null
        val had = vm.library.size; what(); step(at); f(); var t = 0; val left = { listOfNotNull("sending".takeIf { vm.sending != null }, "combining".takeIf { vm.combining != null }, "splitting".takeIf { vm.splitting != null }, "printing".takeIf { vm.printing != null }, "saving".takeIf { vm.saving != null }, "wiping".takeIf { vm.wiping != null },
          "exploding".takeIf { vm.exploding.isNotEmpty() }, "reviving".takeIf { vm.reviving.isNotEmpty() }, "menu".takeIf { vm.menuPeek }, "extra".takeIf { vm.extra != null }, "frames".takeIf { vm.framesOut != null || vm.framesDue.isNotEmpty() }, "parcel".takeIf { Parcel.busy }, "shots".takeIf { vm.shots.isNotEmpty() }, "page".takeIf { vm.pageTurn != null || vm.pageSwap != null }, "deleted".takeIf { vm.deletedTurn != 0 }, "arrivals ${vm.arrivals.size}".takeIf { vm.arrivals.isNotEmpty() }, "arriving ${vm.arrivalPlaying.size}".takeIf { vm.arrivalPlaying.isNotEmpty() }) }
        while (left().isNotEmpty() && t < 14000) { step(96); t += 96 }
        val bad = left(); log.append((if (bad.isEmpty()) "ok   " else "HANGS") + " $w @$at".padEnd(20) + " settled $t, library +" + (vm.library.size - had) + ", " + (vm.message ?: vm.undoOffer) + " " + bad.joinToString() + (if (missed.isEmpty()) "" else " missed " + missed) + "\n")
      } catch (e: Throwable) { log.append("CRASH $w @$at " + e + "\n" + e.stackTrace.take(6).joinToString("\n") + "\n") }
      File(out, "int_$name.txt").writeText(log.toString()); step(600); n++ } }
  /** Out of whatever is open, back to a page with the menu on it. */
  fun home() { var k = 0; while (k++ < 4 && r.onAllNodes(hasText("MENU") and hasClickAction()).fetchSemanticsNodes().isEmpty()) back() }
  fun fresh(n: Int): List<CameraSave.Photo> = List(n) { i -> val u = uniq++; CameraSave.Photo(200 + i, -1, 128, 112, shot(u % 20).also { p -> for (b in 0 until 8) p[b] = (u shr (2 * b) and 3).toByte() }, deleted = false, empty = false, label = "Made up $u") }
  var uniq = 1
  fun intKeep1() = interrupted("keep1", listOf(300, 1500, 2700)) { vm.addToLibrary(fresh(1)) }
  fun intKeep5() = interrupted("keep5", listOf(300, 1500, 2700)) { vm.addToLibrary(fresh(5)) }
  fun intLib5() = interrupted("lib5", listOf(400, 1500, 2700), library = true) { vm.addToLibrary(fresh(5)) }
  fun intGif() = interrupted("gif", listOf(400, 1500, 2700)) { vm.keepAnimation(fresh(3), 250) }
  fun intGifLib() = interrupted("gifLib", listOf(400, 1500, 2700), library = true) { vm.keepAnimation(fresh(3), 250) }
  fun intSplit() = interrupted("split", listOf(200, 900), library = true, prepare = { vm.keepAnimation(fresh(3), 250); step(6000) }) { vm.splitParts(vm.library.first { it.parts != null }.id) }
  fun intPrint() = interrupted("print", listOf(200, 1000)) { vm.previewPrint() }
  fun intSave() = interrupted("save", listOf(200, 900)) { vm.savePhoto(photos[0]) }
  fun intFile() = interrupted("file", listOf(400, 1800), library = true, prepare = { if (vm.libraryPhotos.isEmpty()) { vm.addToLibrary(photos.take(3)); step(5000) } }) { vm.putOnCamera(vm.libraryPhotos.take(1)) }
  fun intDelete() = interrupted("delete", listOf(200, 900)) { vm.deletePhotos(photos.take(1)) }
  fun turn(look: Int) { start("pageLook" to look); hit("Later"); hit("MENU", last = false); step(900); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); sheet("turn$look", 16, 32, 8) }
  fun turnSlide() = turn(0)
  fun turnWipe() = turn(1)
  fun turnIris() = turn(2)
  fun shotFly() { start("phoneCamera" to true); hit("Later"); toPage("CAMERA"); step(900); vm.previewShot(vm.finder!!); sheet("shotFly", 16, 50, 8) }
  fun deletedTurn() { start(); hit("Later"); vm.deletePhotos(photos.take(4)); step(5000); vm.toggleShowDeleted(); sheet("deletedOn", 8, 48, 8); step(600); vm.toggleShowDeleted(); sheet("deletedOff", 8, 48, 8) }
  fun extra(kind: Extra.Kind, n: Int, name: String) { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playExtra(kind, List(n) { photos[it % photos.size] }) }; step(16); sheet(name, 24, if (kind == Extra.Kind.POST) 50 else 72, 8) }
  fun post1() = extra(Extra.Kind.POST, 1, "post1")
  fun post25() = extra(Extra.Kind.POST, 25, "post25")
  fun filmRun() = extra(Extra.Kind.FILM, 6, "filmRun")
  fun backupFile() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSave(SaveFx.Kind.BACKUP) }; step(16); sheet("backupFile", 16, 80, 8) }
  fun palWipe() { start(); hit("Later"); hit(photos[0].title, last = false); step(1500); val was = vm.palette; vm.selectPalette((vm.palettes.indexOfFirst { it.name == was.name } + 3) % vm.palettes.size)
    for (k in 0 until 10) { Thread.sleep(40); step(48); got += "p$k" to front() }; board("palWipe", 4, 5) }
  fun newBits() { start(); r.runOnUiThread { act.setContent { androidx.compose.runtime.CompositionLocalProvider(LocalGbLook provides true, LocalScreenGrid provides GridSpec(4, false, show = false)) { androidx.compose.material3.MaterialTheme(colorScheme = paletteAccentScheme(vm.palette, false)) {
      androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.White).padding(20.dp)) {
        UpdateCard(vm, Release("9.9.9", "Notes", "", 1L, ""), 0.1f, {}); UpdateCard(vm, Release("9.9.9", "Notes", "", 1L, ""), 0.6f, {}); PaperFeed(vm, photos[0], 1) } } } } }
    sheet("newBits", 6, 200, 6) }
  fun turnButton() { start("pageLook" to 0); hit("Later"); r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()).onFirst().performClick(); sheet("turnButton", 8, 40, 8) }
  fun turnMix() = interrupted("turn", listOf(60, 200)) { val all = r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()); if (all.fetchSemanticsNodes().isNotEmpty()) all.onFirst().performClick() }
  fun intPost() = interrupted("post", listOf(200, 700)) { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playExtra(Extra.Kind.POST, photos.take(2)) } }
  fun intShot() = interrupted("shot", listOf(150, 450), prepare = { home(); toPage("CAMERA"); step(900) }) { vm.finder?.let { vm.previewShot(it) } }
  /** Scrolls [node] onto the screen (performScrollTo never ends in a row inside a page with the clock held) and taps it. */
  fun press(node: SemanticsNodeInteraction) { fun mid() = node.fetchSemanticsNode().boundsInRoot
    val up = r.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) and hasAnyDescendant(SemanticsMatcher("it") { it.id == node.fetchSemanticsNode().id }))
    if (up.fetchSemanticsNodes().isNotEmpty()) { val dy = node.fetchSemanticsNode().positionInRoot.y - 900f; up.onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, dy) }; step(500) }
    val b = mid(); if (b.width > 8 && b.height > 8 && b.left >= 0 && b.right <= act.window.decorView.width) node.performClick() else node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
  /** Everything that can be going on, for telling whether a tap did anything. */
  fun going() = listOfNotNull("sending".takeIf { vm.sending != null }, "combining".takeIf { vm.combining != null }, "printing".takeIf { vm.printing != null }, "saving".takeIf { vm.saving != null }, "wiping".takeIf { vm.wiping != null }, "exploding".takeIf { vm.exploding.isNotEmpty() },
    "menu".takeIf { vm.menuPeek }, "extra".takeIf { vm.extra != null }, "frames".takeIf { vm.framesOut != null }, "shots".takeIf { vm.shots.isNotEmpty() }, "page".takeIf { vm.pageTurn != null || vm.pageSwap != null }, "parcel".takeIf { Parcel.busy })
  fun rows(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
  fun moved(a: Bitmap, b: Bitmap): Int { if (a.width != b.width || a.height != b.height) return 99999; val x = rows(a); val y = rows(b); var n = 0; for (i in x.indices) if (x[i] != y[i]) n++; return n }
  /** Every chip and switch on the Effects page, tapped: how much of the screen moves, and which effect played. [loaded] false = no photos anywhere. */
  fun previews(loaded: Boolean, name: String, part: Int, of: Int, vararg p: Pair<String, Any>) { start(*p, *(if (loaded) arrayOf() else arrayOf<Pair<String, Any>>("nosave" to true))); hit("Later"); toPage("SETTINGS"); hit("Effects"); step(900)
    val log = StringBuilder("save ${vm.save != null}\n"); val sel = isSelectable() or isToggleable(); val n = r.onAllNodes(sel).fetchSemanticsNodes().size
    for (i in n * part / of until n * (part + 1) / of) { val node = r.onAllNodes(sel)[i]; val label = runCatching { node.fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString() }.getOrNull() ?: "switch"
      try { press(node); var most = 0; val seen = LinkedHashSet<String>(); var was = front(); var t = 0; while (t < 2400) { step(100); t += 100; seen += going(); if (t % 400 == 0) { val f = front(); if (t > 100) most = maxOf(most, moved(was, f)); was = f } }
        log.append((if (most < 600 && seen.isEmpty()) "DEAD " else "ok   ") + "$i $label".padEnd(28) + " moved $most " + seen + "\n"); File(out, "$name$part.txt").writeText(log.toString()); var z = 0; while (going().isNotEmpty() && z++ < 40) step(100); step(200) } catch (e: Throwable) { log.append("CRASH $i $label ${e.toString().take(200)}\n") } }
    File(out, "$name$part.txt").writeText(log.toString() + "END\n") }
  fun prevLoaded0() = previews(true, "prevLoaded", 0, 4)
  fun prevEmpty0() = previews(false, "prevEmpty", 0, 4)
  fun prevLoaded1() = previews(true, "prevLoaded", 1, 4)
  fun prevEmpty1() = previews(false, "prevEmpty", 1, 4)
  fun prevLoaded2() = previews(true, "prevLoaded", 2, 4)
  fun prevEmpty2() = previews(false, "prevEmpty", 2, 4)
  fun prevLoaded3() = previews(true, "prevLoaded", 3, 4)
  fun prevEmpty3() = previews(false, "prevEmpty", 3, 4)
  /** Every button on a page ([where]), each tapped from a fresh page: what changed, or that nothing did. */
  fun sweep(where: String, gb: Boolean, name: String, loaded: Boolean = true, part: Int = 0, of: Int = 1, open: (() -> Unit)? = null) { start("gbMode" to gb, "phoneCamera" to true, *(if (loaded) arrayOf() else arrayOf<Pair<String, Any>>("nosave" to true))); hit("Later"); if (loaded) { vm.addToLibrary(fresh(3)); step(5000) }
    val log = StringBuilder(); var i = part; val file = "sw_$name$part.txt"
    fun fresh() { var k = 0; while (k++ < 6 && org.robolectric.shadows.ShadowDialog.getShownDialogs().any { it.isShowing }) back(); k = 0
      fun menu() = if (gb) hasText("MENU") and hasClickAction() else hasContentDescription("Menu")
      while (k++ < 5 && r.onAllNodes(menu()).fetchSemanticsNodes().isEmpty()) back()
      val (p, sub) = where.split("/").let { it[0] to it.getOrNull(1) }; r.onAllNodes(menu()).onFirst().performClick(); step(900); pick(p); step(300); if (sub != null) { val all = r.onAllNodes(hasText(sub, ignoreCase = true, substring = true) and hasClickAction()); val n = all.fetchSemanticsNodes(); all[n.indices.minByOrNull { n[it].boundsInRoot.left }!!].performClick(); step(800) }; step(500); open?.invoke(); vm.message = null; vm.undoOffer = null; step(400) }
    while (i < 90) { try { fresh() } catch (e: Throwable) { log.append("LOST $i ${e.toString().take(160)}\n"); break }
      val all = r.onAllNodes(hasClickAction()); val nodes = all.fetchSemanticsNodes(); if (i >= nodes.size) break
      val c = nodes[i].config; fun <T> g(k: androidx.compose.ui.semantics.SemanticsPropertyKey<T>) = c.getOrNull(k)
      val label = (g(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text } ?: g(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString() ?: "(no name)").take(40)
      val off = c.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
      try { val before = front(); val gone = act.isFinishing; press(all[i]); var most = 0; val seen = LinkedHashSet<String>(); repeat(9) { step(130); seen += going(); if (it % 4 == 3) most = maxOf(most, moved(before, front())) }
        val out = org.robolectric.Shadows.shadowOf(act).nextStartedActivityForResult?.intent?.action ?: org.robolectric.Shadows.shadowOf(act).nextStartedActivity?.action
        log.append((if (off) "off  " else if (most < 60 && seen.isEmpty() && out == null && vm.message == null) "DEAD " else "ok   ") + "$i $label".padEnd(46) + " moved $most " + seen + " " + (out ?: "") + " " + (vm.message ?: "") + "\n"); var z = 0; while (going().isNotEmpty() && z++ < 40) step(100); step(200)
      } catch (e: Throwable) { log.append("CRASH $i $label ${e.toString().take(300)}\n" + e.stackTrace.take(5).joinToString("\n") + "\n") }
      File(out, file).writeText(log.toString()); i += of }
    File(out, file).writeText(log.toString() + "END\n") }
  fun swCart0() = sweep("Cartridge", true, "cart", part = 0, of = 3)
  fun swCart1() = sweep("Cartridge", true, "cart", part = 1, of = 3)
  fun swCart2() = sweep("Cartridge", true, "cart", part = 2, of = 3)
  fun swNone0() = sweep("Cartridge", true, "none", false, part = 0, of = 1)
  fun swLib0() = sweep("Library", true, "lib", part = 0, of = 3)
  fun swLib1() = sweep("Library", true, "lib", part = 1, of = 3)
  fun swLib2() = sweep("Library", true, "lib", part = 2, of = 3)
  fun swCam0() = sweep("Camera", true, "cam", part = 0, of = 2)
  fun swCam1() = sweep("Camera", true, "cam", part = 1, of = 2)
  fun swSet0() = sweep("Settings", true, "set", part = 0, of = 1)
  fun swLook0() = sweep("Settings/Look", true, "look", part = 0, of = 2)
  fun swLook1() = sweep("Settings/Look", true, "look", part = 1, of = 2)
  fun swFeel0() = sweep("Settings/Sound & feel", true, "feel", part = 0, of = 1)
  fun swPals0() = sweep("Settings/Palettes", true, "pals", part = 0, of = 2)
  fun swPals1() = sweep("Settings/Palettes", true, "pals", part = 1, of = 2)
  fun swSetCart0() = sweep("Settings/Cartridge", true, "setCart", part = 0, of = 1)
  fun swAbout0() = sweep("Settings/Updates & about", true, "about", part = 0, of = 1)
  fun swCartPlain0() = sweep("Cartridge", false, "cartPlain", part = 0, of = 2)
  fun swCartPlain1() = sweep("Cartridge", false, "cartPlain", part = 1, of = 2)
  fun swLibPlain0() = sweep("Library", false, "libPlain", part = 0, of = 2)
  fun swLibPlain1() = sweep("Library", false, "libPlain", part = 1, of = 2)
  fun swSetPlain0() = sweep("Settings", false, "setPlain", part = 0, of = 1)
  /** A read from the cartridge: [n] photos coming off it, [gap] ms apart. */
  fun parcel(n: Int, gap: Long, name: String) { start(); hit("Later"); val p = List(n) { photos[it % photos.size].let { q -> CameraSave.Photo(it, -1, q.width, q.height, q.pixels, deleted = false, empty = false) } }
    val l = CamViewModel.LiveRead(n); vm.live = l; kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for (q in p) { kotlinx.coroutines.delay(gap); l.photos[q.index] = q } }; sheet(name, 32, 110, 8) }
  fun parcel9() = parcel(9, 60, "parcel9")
  fun parcel15() = parcel(15, 90, "parcel15")
  fun parcelSlow() = parcel(3, 900, "parcelSlow")
  fun book() { start("saveStyle" to 4); vm.previewSave(); step(16); sheet("book", 24, 60) }
  fun growPrev() { start(); hit("Later"); vm.previewGrow(androidx.compose.ui.geometry.Offset(300f, 1500f)); step(16); sheet("growPrev", 16, 80, 8) }
  fun oneSend() { start(); hit("Later"); vm.addToLibrary(photos.take(1)); step(16); sheet("oneSend", 24, 110, 8) }
  fun oneLand() { start(); hit("Later"); vm.addToLibrary(photos.take(1)); step(3300); toPage("LIBRARY"); sheet("oneLand", 24, 90, 8) }
  fun moth() { start("nosave" to true); hit("Later"); toPage("LIBRARY"); sheet("moth", 16, 230, 8) }
  fun opens() { start(); hit("Later"); hit("MENU", last = false); step(900); r.onAllNodes(hasText("PRINT ALL PHOTOS…", ignoreCase = true) and hasClickAction()).onFirst().performClick(); got.clear(); for (k in 0 until 10) { step(32); got += "o$k" to both() }; board("opens", 5, 5) }
  fun vac(cart: Boolean, ok: Boolean, n: Int, name: String) { start("sendLook" to 4); hit("Later"); val res = kotlinx.coroutines.CompletableDeferred<Boolean>(); val m = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
    m.launch { vm.playSend(photos.take(n), move = false, toCart = cart, result = if (cart) res else null) }; m.launch { kotlinx.coroutines.delay(1900); res.complete(ok) }; step(16); sheet(name, 32, 90, 8) }
  fun vacCart() = vac(true, true, 4, "vacCart")
  fun vacFail() = vac(true, false, 3, "vacFail")
  fun vacLib() = vac(false, true, 2, "vacLib")
  fun bitsIn() { start(); hit("Later"); vm.pickLoadEffect(LoadEffect.BITS); val l = CamViewModel.LiveRead(9); val p = photos; vm.live = l; kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for (q in p) { kotlinx.coroutines.delay(150); l.photos[q.index] = q } }; sheet("bitsIn", 24, 90, 8) }
  fun fakeRom() = ByteArray(2 * 0x4000).also { b -> for (n in 0 until 18) { val at = if (n < 9) n * 0x688 else 0x4000 + (n - 9) * 0x688
    for (j in 0 until 96) for (y in 0 until 16) b[at + j * 16 + y] = (when (n % 4) { 0 -> 0x55 shl (y / 2 % 2); 1 -> if (y / 2 % 4 < 2) 0xCC else 0x33; 2 -> if (y % 2 == 0) 0xFF else 0x18; else -> 0x81 or (n * 7) }).toByte()
    for (j in 0 until 136) b[at + 96 * 16 + j] = (j % 96).toByte() } }
  fun framesPage() { start(); hit("Later"); vm.framesCame(fakeRom()); step(100); sheet("framesPage", 32, 110, 8) }
  fun framesOpen() { start(); hit("Later"); r.onAllNodes(hasContentDescription("Photo 1", substring = true) or hasText("01")).onFirst().performClick(); step(900); r.onAllNodes(hasText("Frame:", substring = true, ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(700); vm.framesCame(fakeRom()); got.clear(); for (k in 0 until 20) { step(110); got += "f$k" to both() }; board("framesOpen", 10, 4) }
  /** With sending off: landing on Library still previews. And with it on: hopping into the cartridge. */
  fun prevOff() = previews(false, "prevOff", 11, 20, "sendLook" to 2)
  fun prevOff2() = previews(false, "prevOff", 12, 20, "sendLook" to 2)
  fun prevHop() = previews(false, "prevHop", 11, 20)
  fun prevHop2() = previews(false, "prevHop", 12, 20)
  fun readIn(e: LoadEffect, n: Int) { vm.pickLoadEffect(e); val p = photos.take(n); val had = vm.save; val l = CamViewModel.LiveRead(n); vm.live = l; kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for ((i, q) in p.withIndex()) { kotlinx.coroutines.delay(120); l.photos[i] = q }; var k = 0; while (Parcel.busy && k++ < 180) kotlinx.coroutines.delay(50); if (vm.live === l) vm.live = null } }
  fun intParcel() = interrupted("parcel", listOf(300, 1100, 1700)) { readIn(LoadEffect.PARCEL, 6) }
  fun intBits() = interrupted("bits", listOf(400, 900)) { readIn(LoadEffect.BITS, 4) }
  fun intVac() = interrupted("vac", listOf(300, 900)) { vm.pickSendLook(SendLook.VACUUM); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(3), move = false) } }
  fun intFrames() = interrupted("frames", listOf(300, 1300)) { vm.framesCame(fakeRom()) }
  fun swView0() = sweep("Cartridge", true, "view", part = 0, of = 4) { hit("01"); step(700) }
  fun swView1() = sweep("Cartridge", true, "view", part = 1, of = 4) { hit("01"); step(700) }
  fun swView2() = sweep("Cartridge", true, "view", part = 2, of = 4) { hit("01"); step(700) }
  fun swView3() = sweep("Cartridge", true, "view", part = 3, of = 4) { hit("01"); step(700) }
  fun swViewLib0() = sweep("Library", true, "viewLib", part = 0, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swViewLib1() = sweep("Library", true, "viewLib", part = 1, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swViewLib2() = sweep("Library", true, "viewLib", part = 2, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swViewLib3() = sweep("Library", true, "viewLib", part = 3, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swSel0() = sweep("Cartridge", true, "sel", part = 0, of = 2) { hit("01", long = true); hit("02"); step(400) }
  fun swSel1() = sweep("Cartridge", true, "sel", part = 1, of = 2) { hit("01", long = true); hit("02"); step(400) }
  fun swViewPlain0() = sweep("Cartridge", false, "viewPlain", part = 0, of = 3) { hit("01"); step(700) }
  fun swViewPlain1() = sweep("Cartridge", false, "viewPlain", part = 1, of = 3) { hit("01"); step(700) }
  fun swViewPlain2() = sweep("Cartridge", false, "viewPlain", part = 2, of = 3) { hit("01"); step(700) }
  fun truck(right: Boolean, n: Int, name: String) { start("menuRight" to right); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(n), move = true, truck = true) }; step(16); sheet(name, 40, 100, 8) }
  fun truckRight() = truck(true, 9, "truckRight")
  fun truckSpin() { start("truckSign" to 1); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(3), move = true, truck = true) }; step(1500); sheet("truckSpin", 32, 90, 8) }
  fun menuBoard() { start("phoneCamera" to true); hit("Later"); hit("MENU", last = false); step(900); snap("menu"); back(); hit(photos[0].title, last = false); step(500); snap("viewer"); board("menuBoard", 1, 2) }
  fun truckLeft() = truck(false, 2, "truckLeft")
  /** A full cartridge instead of nine photos. */
  fun many(n: Int, vararg p: Pair<String, Any>) { start(*p); hit("Later"); val f = File(RuntimeEnvironment.getApplication().cacheDir, "many.sav"); f.writeBytes(save(n)); vm.openSaveFile(Uri.fromFile(f)); step(1500) }
  fun drag(up: Float) { r.onAllNodes(hasScrollToIndexAction()).onFirst().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width / 2f, height * 0.7f), androidx.compose.ui.geometry.Offset(width / 2f, height * 0.7f - up), 120) } }
  fun later(f: suspend () -> Unit) { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { f() } }
  /** Everything kept while the page is halfway down: some are further up, some further down. */
  fun scoopAll() { many(30); drag(900f); step(900); later { vm.playSend(photos, move = false) }; step(16); sheet("scoopAll", 32, 75) }
  /** Scrolling while they're being picked up. */
  fun scoopScroll() { many(30); later { vm.playSend(photos.take(12), move = false) }; step(300); drag(500f); sheet("scoopScroll", 24, 60) }
  fun saveMany(st: Int, name: String) { many(12, "saveStyle" to st); step(300); later { vm.playSave(SaveFx.Kind.PHOTO, photos) }; step(16); sheet(name, 24, 100) }
  fun saveFolder() = saveMany(0, "saveFolder")
  fun savePhone() = saveMany(1, "savePhone")
  fun saveDrop() = saveMany(2, "saveDrop")
  fun saveBook() = saveMany(4, "saveBook")
  /** Deleting from an opened backup: the places stay; then Undo. */
  fun places() { many(12); drag(300f); step(700); snap("before"); vm.deletePhotos(listOf(photos[3], photos[7])); step(3500); snap("deleted"); vm.undoDelete(); step(3500); snap("undone"); vm.toggleShowDeleted(); step(900); vm.deletePhotos(listOf(photos[4])); step(3500); snap("shown"); toPage("LIBRARY"); step(900); toPage("CARTRIDGE"); step(900); snap("back again"); board("places", 2, 5) }
  /** The package while the page is scrolled: no second one. */
  fun sizeMenu() { start("gbMode" to false); hit("Later"); hit(photos[0].title, last = false); step(900); hit("Size: ×4"); step(500); snap("menu"); hit("×6"); step(500); snap("picked"); board("sizeMenu", 1, 2) }
  fun parcelScroll() { start(); hit("Later"); vm.pickLoadEffect(LoadEffect.PARCEL); val f = File(RuntimeEnvironment.getApplication().cacheDir, "many.sav"); f.writeBytes(save(30)); val e = RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0); vm.pickBackupEffect(-1); vm.openSaveFile(Uri.fromFile(f)); step(1900); drag(700f); sheet("parcelScroll", 32, 130) }
  /** Opening a backup with the button: the package comes out of the button, quicker than a read. */
  fun backupButton() { start(); hit("Later"); vm.pickLoadEffect(LoadEffect.PARCEL); vm.pickBackupEffect(-1)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "many.sav"); f.writeBytes(save(9))
    vm.openFrom = r.onAllNodes(hasText("Open a backup…")).onFirst().fetchSemanticsNode().boundsInRoot.center
    vm.openSaveFile(Uri.fromFile(f)); step(16); sheet("backupButton", 32, 90) }
  /** A phone picture kept: from the preview onto its own tile. */
  fun importPic() { start("phoneCamera" to true); hit("Later"); vm.addToLibrary(photos.take(4)); step(3000); toPage("Library"); step(1200)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "pic.png"); f.outputStream().use { shotPicture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    vm.startConvert(Uri.fromFile(f)); step(1500); snap("preview"); r.onAllNodes(hasText("Keep in library")).onFirst().performClick(); sheet("importPic", 20, 50) }
  /** The Draw window: a pen stroke, a fill, a stamp, mirror; then kept. */
  fun drawTool() { start(); hit("Later"); vm.addToLibrary(photos.take(3)); step(3000); toPage("Library"); step(900)
    r.runOnUiThread { vm.drawPhoto(vm.library[0].photo(0)) }; step(700); snap("open")
    val pic = r.onAllNodes(hasContentDescription("Drawing")).onFirst()
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.2f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.5f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.4f, height * 0.8f)); up() }; step(300); snap("pen")
    hit("Stamp"); step(300); hit("×2"); pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.7f, height * 0.3f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.75f, height * 0.35f)); up() }; step(300); snap("stamp")
    hit("Text"); step(300); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("Hello!"); step(300)
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.85f)); up() }; step(300); snap("text")
    hit("Mirror"); step(300); snap("mirror"); hit("Undo"); step(300); snap("undo")
    r.onAllNodes(hasText("Keep in library")).onFirst().performClick(); step(16); sheet("drawKeep", 12, 60, 6); board("drawTool", 3, 3) }
  /** Text in the camera's own letters (camera.gb next to the output folder, never in the repo), ours beside it. */
  fun drawText() { val rom = File(out, "../camera.gb"); if (!rom.exists()) { println("TEXT no rom"); return }
    val app = RuntimeEnvironment.getApplication(); val bank = rom.readBytes().copyOfRange(CartFont.BANK * 0x4000, CartFont.BANK * 0x4000 + 0x4000)
    CartFont.find(bank)?.let { CartFont.store(app, it) } ?: run { println("TEXT not found"); return }
    start(); hit("Later"); vm.addToLibrary(photos.take(1)); step(3000); toPage("Library"); step(900)
    r.runOnUiThread { vm.drawPhoto(vm.library[0].photo(0)) }; step(700)
    val pic = r.onAllNodes(hasContentDescription("Drawing")).onFirst()
    hit("Text"); step(300); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("Hello!"); step(300)
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.15f)); up() }; step(300); snap("ours")
    hit("Camera"); step(300); hit("×1"); step(200)
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.85f)); up() }; step(300); snap("camera")
    board("drawText", 2, 1) }
  /** Your own picture as a border (covering, then repeated), and a drawn border. */
  fun myBorders() { val app = RuntimeEnvironment.getApplication(); val pic = Bitmap.createScaledBitmap(shotPicture(), 48, 30, false); KeptFrames.write(app, 7L, pic)
    KeptFrames.store(app, listOf(KeptFrame(7, "Pic", false))); start(); hit("Later"); toPage("Frames"); step(900)
    r.runOnUiThread { vm.useAs(vm.kept.first { it.id == 7L }, 1) }; step(600); snap("border")
    r.runOnUiThread { vm.placeMyFrame(vm.kept.first { it.id == 7L }.copy(tiled = true)) }; step(600); snap("repeat")
    r.runOnUiThread { vm.drawBorder() }; step(900)
    val c = r.onAllNodes(hasContentDescription("Drawing")).onFirst()
    c.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.05f, height * 0.05f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.95f, height * 0.9f)); up() }
    step(200); snap("draw"); r.onAllNodes(hasText("Keep")).onFirst().performClick(); step(900); snap("drawn"); board("myBorders", 2, 2) }
  /** Nothing unlocked yet, plain look: the first unlock (Game Boy) turns Retro mode on and walks to its switch; then Color. */
  fun unlockRetro() { start("nosave" to true, "gbMode" to false); r.runOnUiThread { vm.unlock(IntroStyle.DMG) }; sheet("unlockRetro", 32, 330, 8)
    r.runOnUiThread { vm.unlock(IntroStyle.GBC) }; sheet("unlockColor", 24, 330, 8) }
  /** Every console's theme: the bar and its edge in Retro mode, then the plain look's accents. */
  fun consoleThemes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); val all = listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP)
    all.forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(400); snap(t.label) }
    r.runOnUiThread { vm.toggleGbMode() }; step(600)
    all.forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(400); snap("plain " + t.label) }; board("consoleThemes", 2, 5) }
  /** Copy two photos of the open backup into another backup: they're there after, on top of its own. */
  fun copyToBackup() { start(); hit("Later"); val app = RuntimeEnvironment.getApplication(); val f2 = File(app.cacheDir, "other.sav"); f2.writeBytes(save(3))
    val before = CameraSave(f2.readBytes()).activeCount
    r.runOnUiThread { vm.copyTo(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(2), Uri.fromFile(f2)) }; step(3000)
    val after = CameraSave(f2.readBytes())
    File(System.getProperty("frames.out")!!, "copyToBackup.txt").writeText("before $before after ${after.activeCount} same ${after.photos.filter { !it.deleted }.count { p -> vm.save!!.photos.any { it.pixels.contentEquals(p.pixels) } }} msg ${vm.message}\n")
    snap("after"); board("copyToBackup", 2, 1) }
  /** Player intro: the hesitation, caught every 90 ms: up onto its edge, hanging there, back down, twice. */
  fun playerRock() { start("nosave" to true, "introOn" to true, "intro" to "GBP", "theme" to "GBP"); r.runOnUiThread { vm.playIntro() }
    step(GBP_HOP / 2 - 20); for (k in 0 until 15) { step(40); got += "${k * 80}" to front() }; board("playerRock", 3, 5) }
  fun playerIntro() { start("nosave" to true, "introOn" to true, "intro" to "GBP", "theme" to "GBP"); r.runOnUiThread { vm.playIntro() }; sheet("playerIntro", 50, 100, 10, k = 2) }
  /** A made-up Player border: a blue-green gradient with stripes around the black screen. */
  private fun playerBorder(): Bitmap = Bitmap.createBitmap(IntArray(304 * 224) { i -> val x = i % 304; val y = i / 304
    if (x in 32..271 && y in 32..191) 0xFF000000.toInt() else if ((x + y) / 6 % 2 == 0) (0xFF000000.toInt() or ((40 + y / 2) shl 8) or (120 + x / 4)) else 0xFF203060.toInt() }, 304, 224, Bitmap.Config.ARGB_8888)
  fun playerBorders() { val app = RuntimeEnvironment.getApplication(); KeptFrames.write(app, 9L, playerBorder())
    KeptFrames.store(app, listOf(KeptFrame(9, "Player Stripes", true, player = true))); app.getSharedPreferences("settings", 0).edit().putLong("around", 9L).commit(); start(); hit("Later")
    hit(photos[0].title, last = false); step(700); hit("Border"); step(500); snap("viewer"); hit("Stretch"); step(600); snap("stretched"); back(); step(500); toPage("Frames"); step(900); snap("page"); board("playerBorders", 2, 2) }
  fun superIntro() { start("nosave" to true, "introOn" to true, "intro" to "SGB", "theme" to "SGB"); r.runOnUiThread { vm.playIntro() }; sheet("superIntro", 24, 120) }
  fun intTruck() = interrupted("truck", listOf(500, 1500, 2700)) { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false, truck = true) } }
  /** A made-up Super Game Boy border: stripes and dots around a see-through hole. */
  private fun border(k: Int): Bitmap = Bitmap.createBitmap(IntArray(256 * 224) { i -> val x = i % 256; val y = i / 256
    if (x in 48..207 && y in 40..183) 0 else if (x in 44..211 && y in 36..187) 0xFFF8E8B0.toInt() else if (hypot((x % 32) - 16f, (y % 32) - 16f) < 7) listOf(0xFFF8D030, 0xFFF870A0)[k % 2].toInt() else if (y / 8 % 2 == 0) listOf(0xFF3048A0, 0xFF902858)[k % 2].toInt() else listOf(0xFF283C88, 0xFF782048)[k % 2].toInt() }, 256, 224, Bitmap.Config.ARGB_8888)
  private fun withBorders(vararg p: Pair<String, Any>) { val app = RuntimeEnvironment.getApplication(); for (k in 0..1) KeptFrames.write(app, 5L + k, border(k)); KeptFrames.write(app, 7L, shotPicture())
    KeptFrames.store(app, listOf(KeptFrame(5, "MADE UP GAME", true, palettes = listOf(listOf(0xFFF8E0, 0xF8D030, 0x3048A0, 0x182040), listOf(0xF8F8F8, 0xF870A0, 0x803060, 0x201028))), KeptFrame(6, "MADE UP GAME 2", true), KeptFrame(7, "My frame", false))); app.getSharedPreferences("settings", 0).edit().putLong("around", 5L).commit(); start(*p); hit("Later") }
  private fun shotPicture() = Bitmap.createBitmap(IntArray(320 * 200) { i -> val c = scene(2, i % 320 * 128 / 320, i / 320 * 112 / 200); 0xFF000000.toInt() or c }, 320, 200, Bitmap.Config.ARGB_8888)
  fun borders() { withBorders(); hit(photos[0].title, last = false); step(600); snap("viewer"); hit("SGB border"); step(400); snap("around"); hit("Frame"); step(300); hit("My frame"); step(300); snap("mine"); back(); vm.gameOffer = CamViewModel.GameOffer("MADE UP GAME", true, 0x8000); step(300); snap("offer"); board("borders", 3, 6) }
  fun bordersPlain() { withBorders("gbMode" to false); hit(photos[0].title, last = false); step(600); snap("viewer"); hit("SGB border: MADE UP GAME"); step(400); snap("around"); board("bordersPlain", 3, 2) }
  /** Something started with a photo open, as what's in front, every [ms]. */
  private fun strip(name: String, n: Int, ms: Long, cols: Int) { repeat(n) { step(ms); got += "${it * ms}" to front() }; board(name, 4, cols) }
  private fun touch(t: String) { r.mainClock.autoAdvance = false; r.onAllNodes(hasText(t, ignoreCase = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); Thread.sleep(300) }
  fun viewSave() { withBorders(); hit(photos[0].title, last = false); step(600); Thread.sleep(400); step(300); touch("Save"); strip("viewSave", 18, 80, 9) }
  fun viewBook() { withBorders("saveStyle" to SaveStyle.BOOK.ordinal); hit(photos[0].title, last = false); step(600); Thread.sleep(400); step(300); touch("Save"); strip("viewBook", 16, 90, 8) }
  fun viewKeep() { withBorders(); hit(photos[0].title, last = false); step(600); Thread.sleep(400); step(300); touch("Keep"); strip("viewKeep", 18, 70, 9) }
  /** Colours of a frame and a border, the game's own palettes, a colour photo's viewer, Merge… and Combine colors lined up. */
  fun inks() { withBorders(); val app = RuntimeEnvironment.getApplication(); KeptFrames.store(app, KeptFrames.load(app).map { if (it.id == 5L) it.copy(palettes = listOf(listOf(0xFFF8E0, 0xF0A040, 0xA04020, 0x201008), listOf(0xE0F8F8, 0x60B0E0, 0x3050A0, 0x101030))) else it })
    vm.javaClass.declaredMethods.first { it.name.startsWith("setKept") }.apply { isAccessible = true }.invoke(vm, KeptFrames.load(app)); step(300)
    hit(photos[0].title, last = false); step(500); hit("Palette"); step(300); snap("game palettes"); hit("Game 1"); step(900); snap("game 1"); hit("SGB border"); step(300); hit("Colors: Own colors"); step(300); snap("border colors"); hit("As photo"); step(500); snap("same as photo")
    hit("Frame"); hit("My border"); hit("Colors: As photo"); step(300); hit("Gray"); step(500); snap("frame colors"); back()
    vm.combineRequest = photos.take(3); step(900); snap("combine"); back(); snap("back does nothing"); hit("Discard"); vm.merging = photos.take(3); step(900); hit("2"); step(300); snap("merge"); board("inks", 2, 5) }
  fun slots() { start("phoneCamera" to true, "colorStyle" to 2); hit("Later"); toPage("CAMERA"); step(900); snap("camera"); board("slots", 2, 2) }
  /** Every screen look in the viewer, all consoles unlocked. */
  fun screenLooks() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); hit(photos[0].title, last = false); step(700)
    listOf("Original", "Pocket", "Light", "Color", "Advance", "SP", "Smooth", "Soft", "CRT", "TV").forEach { hit(it); step(900); snap(it) }; board("screenLooks", 3, 5) }
  /** Each console theme's screen grid and settings boxes at full size (Look page). */
  fun consoleGrids() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbGrid" to true); hit("Later"); toPage("Settings"); step(900); hit("Look"); step(700)
    listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB).forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(500); snap(t.label) }; board("consoleGrids", 1, 4) }
  /** Super and Player: their menus at the bottom, the Player look on two pages. */
  /** Each console theme's page and an open photo's window. */
  fun consoleWindows() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later")
    listOf(IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP).forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(600); snap(t.label)
      hit(photos[0].title, last = false); step(1000); snap(t.label + " photo"); back(); step(700) }
    board("consoleWindows", 2, 4) }
  /** Player cubes while the album scrolls, a little at a time: their sides should turn slowly. Then the dock's Menu. */
  fun cubeScroll() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(30); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(800); snap("top")
    for (k in 1..4) { drag(160f); step(700); snap("down $k") }
    r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(600); hit("Menu", last = false); step(900); snap("Super menu")
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(600); hit("Menu", last = false); step(900); snap("Player menu"); board("cubeScroll", 1, 7) }
  /** Player: photos filling in (Fly in, Data bits, Package) land inside their glass blocks; the page is cut along the dock's curve. */
  fun playerFill() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(800)
    for (e in listOf(LoadEffect.FLY, LoadEffect.BITS, LoadEffect.PARCEL)) { vm.live = null; step(200); readIn(e, 9); for (k in 1..4) { step(500); snap("${e.label} $k") } }
    many(30); step(800); drag(400f); step(700); snap("curve"); board("playerFill", 2, 7) }
  /** Player: bigger blocks, a picked one come near, a stamp and an explosion moving the whole block; Advance's letters. */
  /** Player: three blocks picked, caught a beat apart: they sway and drift together, each a little behind the one before. */
  fun playerWave() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(900)
    fun tile(i: Int) = r.onAllNodes(hasContentDescription(vm.save!!.photos.first { it.index == i }.title) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val at = tile(ps[0].index); r.onRoot().performTouchInput { down(at) }; step(900); r.onRoot().performTouchInput { up() }; step(500)
    for (k in listOf(1, 4)) { val c = tile(ps[k].index); r.onRoot().performTouchInput { click(c) }; step(500) }
    for (k in 1..6) { step(450); got += "beat $k" to front() }; board("playerWave", 2, 6) }
  fun playerCubes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(900); snap("blocks")
    fun tile(i: Int) = r.onAllNodes(hasContentDescription(vm.save!!.photos.first { it.index == i }.title) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    val at = tile(vm.save!!.photos.first().index); r.onRoot().performTouchInput { down(at) }; step(900); r.onRoot().performTouchInput { up() }; step(700); snap("picked")
    hit("Cancel", last = false); step(700)
    val two = vm.save!!.photos.filter { !it.deleted && !it.empty }.take(1)
    r.runOnUiThread { vm.deletePhotos(two) }; for (k in 1..4) { step(150); snap("stamp $k") }; step(2500)
    r.runOnUiThread { vm.toggleShowDeleted() }; step(600)
    val gone = vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)
    r.runOnUiThread { vm.forgetPhotos(gone) }; for (k in 1..4) { step(180); snap("boom $k") }; step(2500); snap("after")
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBA) }; step(900); snap("Advance"); board("playerCubes", 2, 6) }
  /** Survey: every effect caught twice mid-play in one theme, to see which still look like the Game Boy's in the others. */
  fun survey(t: IntroStyle) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val list = listOf<Pair<String, () -> Unit>>(
      "send" to { vm.previewSend() }, "package" to { vm.previewBundle() }, "move all" to { vm.previewMove() }, "save" to { vm.previewSave() },
      "combine" to { vm.previewCombine() }, "print" to { vm.previewPrint() }, "delete" to { vm.previewDelete(ps[4].index) }, "recover" to { vm.previewRevive(ps[4].index) },
      "erase" to { vm.previewErase(ps[6].index, ps[7].index) }, "plug in" to { vm.pickPlugLook(PlugLook.entries.first { it.overlay }) },
      "fly in" to { readIn(LoadEffect.FLY, 6) }, "package in" to { readIn(LoadEffect.PARCEL, 6) })
    for ((n, f) in list) { r.runOnUiThread { f() }; step(200); got += "$n 200" to front(); step(300); got += "$n 500" to front(); step(400); got += "$n 900" to front(); step(600); got += "$n 1500" to front(); step(3000); vm.message = null; vm.undoOffer = null; step(300) }
    board("survey${t.name}" + (if (vm.ctrDark == CtrDark.DARK) "dark" else ""), 3, 12) }
  /** (Scrolled with ScrollBy: performScrollTo waits for the picked photos to stop moving, and they never do.) The bar for picked photos in the Library, at its Remove: red where the look has a red, the rest not. */
  fun pickedDelete() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12, "gbMode" to true); vm.addToLibrary(photos.take(5)); step(3000); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(4000)
    for ((t, dark) in listOf(IntroStyle.DMG to false, IntroStyle.GBC to false, IntroStyle.SGB to false, IntroStyle.GBP to false, IntroStyle.CTR to false, IntroStyle.CTR to true)) {
      r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT) }; step(1500); vm.message = null
      hit(vm.libraryPhotos[1].title, last = false, long = true); step(300); try { r.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText("Share", ignoreCase = true))).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(900f, 0f) } } catch (e: Throwable) { missed += "delete ${t.label}" }; step(300); snap(t.label + if (dark) " dark" else ""); hit("Cancel") }
    board("pickedDelete", 3, 6) }
  /** 3DS buttons in each page's colour, light then dark: chosen chips, main buttons, sliders, a warning. */
  fun ctrButtons() { many(12, "gbMode" to true); vm.addToLibrary(photos.take(5)); step(3000); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }
    for (dark in listOf(false, true)) { r.runOnUiThread { vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT); vm.wantPage = Page.ALBUM }; step(1800); vm.message = null
      hit(photos[1].title, last = false, long = true); snap("picked $dark"); hit("Cancel")
      for (p in listOf(Page.LIBRARY, Page.CAMERA, Page.FRAMES, Page.SETTINGS)) { r.runOnUiThread { vm.wantPage = p }; step(1800); if (p == Page.SETTINGS) { r.runOnUiThread { vm.openSettings("CARTRIDGE") }; step(900) }
        if (p == Page.LIBRARY) hit(vm.libraryPhotos[1].title, last = false, long = true); snap("$p $dark"); if (p == Page.LIBRARY) hit("Cancel") }
      hit("Erase all save data…"); snap("erase $dark"); hit("Cancel"); r.runOnUiThread { vm.openSettings(null) }; step(500) }
    board("ctrButtons", 2, 6) }
  /** Every window on screen drawn over each other where it stands, pop-up menus too ([front] only has the dialog). */
  private fun allWindows(): Bitmap { val b = frame().copy(Bitmap.Config.ARGB_8888, true); val c = android.graphics.Canvas(b)
    for (v in android.view.inspector.WindowInspector.getGlobalWindowViews().drop(1)) { if (v.width == 0) continue; val at = IntArray(2); v.getLocationOnScreen(at); val lp = v.layoutParams as? android.view.WindowManager.LayoutParams
      if (v.width >= b.width && v.height >= b.height) c.drawColor(0x99000000.toInt())
      c.save(); c.translate((if (at[0] != 0) at[0] else lp?.x ?: 0).toFloat(), (if (at[1] != 0) at[1] else lp?.y ?: 0).toFloat()); v.draw(c); c.restore() }
    return b }
  /** The menus under a photo in the looks that have them: palette, frame, border, size. */
  fun photoMenus() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (t in listOf(null, IntroStyle.GBP, IntroStyle.CTR)) { withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(CtrDark.DARK) }; step(1500); vm.message = null; val n = t?.label ?: "Plain"
      r.runOnUiThread { vm.selectPalette(vm.palettes.size - 4) }
      for (m in listOf("Palette: ", "Size: ")) { hit(photos[1].title); step(600)
        val chip = r.onAllNodes(hasText(m, substring = true) and hasClickAction()); if (chip.fetchSemanticsNodes().isEmpty()) { back(); continue }
        chip.onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(900); got += "$n ${m.trim()}" to allWindows(); back(); step(300); back(); step(500) }
      scen.close() }
    board("photoMenus", 3, 8) }
  private fun inLook(t: IntroStyle, n: Int) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(n); r.runOnUiThread { vm.pickTheme(t) }; step(1000); vm.message = null }
  private fun peeks(name: String, n: Int, ms: Long) { for (k in 1..n) { step(ms); got += "$name $k" to front() } }
  /** Player: a block breaks down whole, glass and all (Shredder, Explode), and is built back up (Develop). */
  fun blockBreaks() { inLook(IntroStyle.GBP, 9); r.runOnUiThread { if (!vm.showDeleted) vm.toggleShowDeleted() }; step(500)
    for ((k, l) in listOf(DeleteLook.SHRED, DeleteLook.EXPLODE).withIndex()) { r.runOnUiThread { vm.pickDeleteLook(l); vm.deletePhotos(vm.save!!.photos.filter { !it.empty && !it.deleted }.let { listOf(it[k], it[k + 3]) }) }; peeks(l.label, 6, 170); step(1500); vm.message = null }
    r.runOnUiThread { vm.pickReviveLook(ReviveLook.DEVELOP); vm.recoverPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }) }; peeks("Develop", 6, 150); board("blockBreaks", 2, 6) }
  /** Player: Wipe takes the blocks with it; and every load-in builds its blocks from nothing. */
  fun blockBuilds() { inLook(IntroStyle.GBP, 9)
    r.runOnUiThread { vm.pickEraseLook(EraseLook.WIPE); vm.previewErase(*vm.save!!.photos.filter { !it.empty }.map { it.index }.toIntArray()) }; peeks("Wipe", 6, 200); step(2500); vm.message = null
    // One photo at a time, held until it's in, as a read does.
    for (e in listOf(LoadEffect.FLY, LoadEffect.TETRIS, LoadEffect.SCANLINE, LoadEffect.SHUFFLE)) { r.runOnUiThread { vm.pickLoadEffect(e); vm.live = null }; step(200)
      val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4] }; peeks(e.label, 6, if (e == LoadEffect.FLY) 200 else 110) }
    r.runOnUiThread { vm.live = null }; step(300)
    board("blockBuilds", 2, 6) }
  /** A look's own effects, nothing picked: sending four, deleting, merging, and a read coming in. */
  private fun ownFx(t: IntroStyle) { inLook(t, 9); fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(4), move = false) } }; peeks("send ${vm.sendLookNow}", 7, 330); step(4000)
    r.runOnUiThread { vm.previewDelete(ph()[4].index) }; peeks("delete ${vm.deleteLook}", 7, 140); step(1500)
    r.runOnUiThread { vm.previewCombine() }; peeks("merge ${vm.combineLookNow}", 7, 260); step(3000)
    val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4] }; peeks("load ${vm.loadEffect}", 7, 130); board("own$t", 2, 7) }
  fun ownDMG() = ownFx(IntroStyle.DMG)
  fun ownGBC() = ownFx(IntroStyle.GBC)
  fun ownSGB() = ownFx(IntroStyle.SGB)
  fun ownCTR() = ownFx(IntroStyle.CTR)
  /** The effects only one console has: presents and Layers (3DS), Poof and Pile up (Super), Curtain (Color). */
  fun newFx() { fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    inLook(IntroStyle.CTR, 9); val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4]; l.photos[5] = photos[5] }; peeks("Presents", 8, 120); r.runOnUiThread { vm.live = null }; step(600)
    r.runOnUiThread { vm.previewCombine() }; step(500); peeks("Layers", 8, 240); step(3000)
    r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(1000); r.runOnUiThread { vm.previewDelete(ph()[4].index) }; peeks("Poof", 8, 95); step(1500)
    r.runOnUiThread { vm.previewCombine() }; step(600); peeks("Pile up", 8, 180); step(3000)
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBC) }; step(1000); r.runOnUiThread { vm.turnPage(true, false) { vm.wantPage = Page.LIBRARY } }; peeks("Curtain", 8, 70); board("newFx", 2, 8) }
  /** Color's page switch, both ways and out of the menu. */
  fun curtain() { inLook(IntroStyle.GBC, 9); r.runOnUiThread { vm.turnPage(true, false) { vm.wantPage = Page.LIBRARY } }; peeks("on", 6, 85); step(800); r.runOnUiThread { vm.turnPage(false, false) { vm.wantPage = Page.ALBUM } }; peeks("back", 6, 85); board("curtain", 2, 6) }
  /** The 3D photo's window in every look: the wiggle, then the 3D glasses format. */
  fun view3d() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun eye(dx: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt()); val p = Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or (i * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 18).toFloat(), p) } }
    val f = File(app.cacheDir, "HNI_0001.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0)), jpeg(eye(6)))) }
    start("gbMode" to false); hit("Later"); r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(f))) }; repeat(12) { Thread.sleep(50); step(48) }
    fun settle(n: Int = 8) = repeat(n) { Thread.sleep(40); step(60) }
    for (t in IntroStyle.entries) { r.runOnUiThread { vm.stereoOpen = null; if (t != IntroStyle.OFF) { if (!vm.gbMode) vm.toggleGbMode(); vm.pickTheme(t) } }; step(900); vm.message = null
      r.runOnUiThread { vm.pickStereoExport(null); vm.stereoOpen = vm.stereoFiles.first() }; settle(14); got += "${t.label} wiggle" to allWindows()
      r.runOnUiThread { vm.pickStereoExport(Stereo.Layout.GLASSES) }; settle(); got += "${t.label} glasses" to allWindows() }
    board("view3d", 2, 7) }
  /** Real 3DS photos (FRAMES_DIR/3ds, never in the repo): the depth each one keeps against how far its parts really are apart; then opened with it. */
  fun ownDepth3d() { val fs = File(out, "../3ds").listFiles { f -> f.name.endsWith(".MPO", true) }!!.sorted(); val log = StringBuilder()
    for (f in fs) { val b = f.readBytes(); val (l, rr) = Stereo.eyes(b)!!; val lb = android.graphics.BitmapFactory.decodeByteArray(l, 0, l.size); val rb = android.graphics.BitmapFactory.decodeByteArray(rr, 0, rr.size)
      val ll = luma(lb); val lr = luma(rb); val d = CtrPhoto.depth(b)
      val parts = listOf(0.25f, 0.5f, 0.75f).map { y -> listOf(0.2f, 0.4f, 0.6f, 0.8f).map { x -> Stereo.lineUp(ll, lr, lb.width, lb.height, x, y, d).first } }
      log.append("${f.name} ${lb.width}x${lb.height} depth=$d shift=${d?.let { CtrPhoto.toShift(it, lb.height) }} middle=${Stereo.align(ll, lr, lb.width, lb.height)} parts=$parts\n") }
    File(out, "ownDepth3d.txt").writeText(log.toString())
    RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "DMG", "theme" to "DMG"); hit("Later"); r.runOnUiThread { vm.openStereoFiles(fs.take(2).map { android.net.Uri.fromFile(it) }) }; repeat(20) { Thread.sleep(50); step(48) }
    r.runOnUiThread { vm.pickStereoExport(Stereo.Layout.GLASSES); vm.message = null; vm.stereoOpen = vm.stereoFiles.first() }; repeat(25) { Thread.sleep(60); step(60) }; got += "own depth" to allWindows()
    r.runOnUiThread { vm.pickStereoExport(null) }; repeat(8) { Thread.sleep(40); step(60) }; got += "wiggle" to allWindows()
    if (!vm.stereoPoint) r.runOnUiThread { vm.turnStereoPoint(true) }; repeat(4) { step(60) }; got += "Point on, none set" to allWindows()
    r.runOnUiThread { vm.setStereoDepth(vm.stereoFiles.first(), androidx.compose.ui.geometry.Offset(0.3f, 0.6f)) }; repeat(15) { Thread.sleep(60); step(60) }; got += "own point" to allWindows()
    board("ownDepth3d", 1, 4) }
  /** The page scrolled while photos leave their tiles: Save, then the send, in a pixel look, the Player and the 3DS. */
  fun scrollFx() { inLook(IntroStyle.DMG, 30)
    fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }.take(9)
    fun up(n: String) { for (k in 1..5) { if (k in 2..4) r.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.55f, durationMillis = 60) }; step(110); got += "$n $k" to front() } }
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t) }; step(900)
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph()) } }; step(60); up("${t.label} save"); repeat(20) { step(200) }
      r.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.9f, durationMillis = 100) }; step(900)
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(6), move = false) } }; step(500); up("${t.label} send"); repeat(30) { step(200) }
      r.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.9f, durationMillis = 100) }; step(900) }
    board("scrollFx", 3, 10) }
  /** Presents close up: an empty place, the box, the print coming out with its frame. */
  fun presents() { inLook(IntroStyle.CTR, 9); val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4] }; peeks("Presents", 12, 95); board("presents", 2, 6) }
  /** Player: the grid's blocks at rest, picked and with a glass front, then the same blocks as they lift off for Save, Send and Combine: one cube ([GlassShell]). */
  fun oneCube() { inLook(IntroStyle.GBP, 9); fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    got += "grid" to front()
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph().take(6)) } }; for (k in 0..4) { step(if (k == 0) 32 else 140); got += "save $k" to front() }; repeat(20) { step(200) }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(4), move = true) } }; for (k in 0..2) { step(if (k == 0) 48 else 260); got += "send $k" to front() }; repeat(30) { step(200) }
    r.runOnUiThread { vm.previewCombine() }; step(500); for (k in 0..1) { step(300); got += "combine $k" to front() }; repeat(20) { step(200) }
    r.runOnUiThread { PlayerLook.closedFront = true }; step(300); got += "glass front" to front()
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph().take(6)) } }; step(500); got += "glass front save" to front(); repeat(20) { step(200) }; r.runOnUiThread { PlayerLook.closedFront = false }
    hit("01", long = true); step(500); hit("05"); step(700); got += "picked" to front()
    board("oneCube", 2, 7) }
  /** The camera's tall frames off a ROM next to the output folder (never in the repo): on the Frames page, on a photo, in the strip. */
  fun tallFrames() { val rom = File(out, "../camera.gb"); if (!rom.exists()) { println("TALL no rom"); return }
    inLook(IntroStyle.DMG, 9); r.runOnUiThread { vm.openGames(listOf(android.net.Uri.fromFile(rom))) }
    var w = 0; while (vm.kept.none { "tall" in it.name } && w++ < 300) { Thread.sleep(50); step(50) }; repeat(60) { Thread.sleep(10); step(100) }; vm.message = null
    println("TALL ${vm.kept.map { it.name to it.top }}")
    val tall = vm.kept.filter { "tall" in it.name }; got += "page" to front()
    r.runOnUiThread { vm.pickAround(0L); vm.pickMyFrame(tall.first().id) }; step(600); got += "picked" to front()
    r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(1200); hit("01"); repeat(12) { Thread.sleep(40); step(100) }; got += "photo" to allWindows()
    r.runOnUiThread { vm.pickMyFrame(tall.last().id) }; repeat(8) { Thread.sleep(40); step(100) }; got += "last" to allWindows()
    r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; repeat(10) { Thread.sleep(40); step(120) }; got += "3DS" to allWindows()
    // One or the other: a border lets go of a tall frame, a tall frame of the border.
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBP); vm.pickAround(vm.borders.first().id) }; repeat(10) { Thread.sleep(40); step(120) }; println("TALL border ${vm.frame} ${vm.around != 0L}"); got += "a border" to allWindows()
    r.runOnUiThread { vm.pickMyFrame(tall[2].id) }; repeat(10) { Thread.sleep(40); step(120) }; println("TALL frame ${vm.frame} ${vm.around != 0L}"); got += "Player" to allWindows()
    // Printing one: a roll, a cut label (too small for the grid) and a receipt.
    r.runOnUiThread { vm.pickTheme(IntroStyle.DMG); for ((m, id) in listOf(PrinterModel.QL to "62", PrinterModel.QL to "62x29", PrinterModel.EPSON to PrinterModel.EPSON.media.first().id)) vm.addPrinter(SavedPrinter(m, "Printer $id", "192.0.2.1${id.length}", 9100, id)) }; step(600)
    hit("Print"); repeat(10) { Thread.sleep(40); step(120) }; got += "print" to allWindows()
    board("tallFrames", 1, 8) }
  /** Draw's stamps by kind, off both cameras' ROMs next to the output folder (never in the repo), one of each put on. */
  fun stampKinds() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }
    inLook(IntroStyle.DMG, 9); r.runOnUiThread { vm.addToLibrary(photos.take(2)) }; step(3000)
    for ((k, f) in roms.withIndex()) { r.runOnUiThread { vm.openGames(listOf(android.net.Uri.fromFile(f))) }; repeat(160) { Thread.sleep(25); step(50) }; println("STAMPS $k ${vm.stamps.map { it.first to it.second.size }}") }
    vm.message = null; r.runOnUiThread { vm.wantPage = Page.ALBUM; vm.pickAround(0L); vm.updateFrame(FrameMode.NONE) }; step(1500)
    hit("01"); repeat(8) { Thread.sleep(40); step(100) }; hit("Draw"); step(900); hit("Stamp"); step(400)
    for (n in listOf("Faces", "Pictures", "Symbols", "GBCam")) { hit(n); step(400); got += n to allWindows() }
    for (t in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t) }; repeat(8) { Thread.sleep(30); step(120) }; hit("Pictures"); step(400); got += t.name to allWindows() }
    board("stampKinds", 1, 7) }
  /** Print with copies, in every look; then to a pretend printer on this computer that counts what it gets. */
  fun printCopies() { val got9 = java.util.concurrent.atomic.AtomicInteger(); val sizes = java.util.concurrent.CopyOnWriteArrayList<Int>(); val srv = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    Thread { runCatching { while (true) srv.accept().use { s -> sizes += s.getInputStream().readBytes().size; got9.incrementAndGet() } } }.apply { isDaemon = true }.start()
    for (t in listOf(IntroStyle.DMG, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { inLook(t, 9)
      if (vm.printers.isEmpty()) r.runOnUiThread { vm.addPrinter(SavedPrinter(PrinterModel.EPSON, null, "127.0.0.1", srv.localPort, "80")) }; step(300)
      hit("01"); repeat(8) { Thread.sleep(40); step(100) }; hit("Print"); repeat(8) { Thread.sleep(40); step(100) }; hit("+"); step(300); hit("+"); step(300); got += t.name to allWindows()
      if (t == IntroStyle.DMG) { r.onNode(hasText("PRINT 3", ignoreCase = true) and hasClickAction()).performClick(); repeat(6) { Thread.sleep(30); step(420); got += "out $it" to allWindows(); println("COPIES out $it ${vm.printing?.photos?.size} ${vm.busy}") }; repeat(60) { Thread.sleep(50); step(150) }; got += "sent" to allWindows(); println("COPIES ${got9.get()} ${sizes.toSet().size} said ${vm.message}") }
      back(); step(600); back(); step(600) }
    srv.close(); board("printCopies", 1, 11) }
  /** Calibrating a printer in every look: by hand, a strip to a pretend printer, a made-up photo of it, the suggestion used, a row picked. */
  fun calDMG() = calibrate(IntroStyle.DMG); fun calGBA() = calibrate(IntroStyle.GBA); fun calGBP() = calibrate(IntroStyle.GBP); fun calCTR() = calibrate(IntroStyle.CTR)
  private fun calibrate(t: IntroStyle) { val jobs = java.util.concurrent.atomic.AtomicInteger(); val srv = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    Thread { runCatching { while (true) srv.accept().use { s -> s.getInputStream().readBytes(); jobs.incrementAndGet() } } }.apply { isDaemon = true }.start()
    fun wait(n: Int) = repeat(n) { Thread.sleep(40); step(100) }
    fun p() = vm.printers.first()
    fun down(y: Float) { r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, y) }; wait(8) }
    inLook(t, 9); println("CAL start")
      if (vm.printers.isEmpty()) r.runOnUiThread { vm.addPrinter(SavedPrinter(PrinterModel.QL, null, "127.0.0.1", srv.localPort, "62")); vm.addPrinter(SavedPrinter(PrinterModel.EPSON, null, "192.0.2.10", 9100, "80")) }; step(300)
      r.runOnUiThread { vm.setPrintScale(p(), 1.0); vm.wantPage = Page.SETTINGS }; wait(20); hit("Printers"); wait(8); got += t.name to allWindows()
      hit("Calibrate", last = false); wait(12); hit("+"); wait(4); hit("+"); wait(12); got += "by hand" to allWindows(); println("CAL ${t.name} by hand ${vm.printScale(p())} jobs ${jobs.get()} order ${vm.printers.map { it.model.name }}")
      if (vm.lastStrip(p()) == null) hit("Print test strip"); wait(40); println("CAL strip ${vm.lastStrip(p())} jobs ${jobs.get()} said ${vm.message}")
      // The photo: the print as it comes out, on a table, turned a little.
      val d = PrintJobs.calibration(p().media, vm.lastStrip(p())!!); val look = Bitmap.createBitmap(PrintJobs.thermalLook(d, ThermalProfile.QL), d.w, d.h, Bitmap.Config.ARGB_8888)
      val b = Bitmap.createBitmap(d.w * 5 / 2, d.h * 5 / 2, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.drawColor(0xFF6A5040.toInt()); val k = 2f
      c.translate(d.w * 1.25f, d.h * 1.25f); c.rotate(7f); c.scale(k, k); c.drawBitmap(look, -d.w / 2f, -d.h / 2f, null)
      val f = File(RuntimeEnvironment.getApplication().cacheDir, "strip-photo.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
      r.runOnUiThread { vm.readStrip(p(), Uri.fromFile(f)) }; repeat(200) { if (vm.stripSeen == null) { Thread.sleep(50); step(50) } }; wait(4)
      println("CAL photo ${vm.stripSeen?.best?.let { "${it.scale} ${it.light} ${it.dark} ${it.off}" }} said ${vm.message}")
      down(1100f); got += "photo" to allWindows()
      r.onAllNodes(hasText("Use ", substring = true, ignoreCase = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); wait(8); got += "used" to allWindows(); println("CAL used ${vm.printScale(p())}")
      down(1100f); got += "rows" to allWindows()
      now("4"); wait(4); println("CAL row 4 ${vm.printScale(p())} jobs ${jobs.get()}")
    srv.close(); board("cal${t.name}", 1, 5) }
  /** Super: its own send is the vacuum. */
  fun superVacuum() { inLook(IntroStyle.SGB, 9); r.runOnUiThread { vm.pickSendLook(null); kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.empty }.take(3), move = false) } }; peeks("${vm.sendLookNow}", 12, 260); board("superVacuum", 2, 6) }
  /** Skipping an intro stops its sound, in every look; watched to the end it rings out. Printed: which sounds play before and after the tap. */
  fun introSkip() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later"); if (!vm.gbSounds) r.runOnUiThread { vm.toggleGbSounds() }; if (!vm.soundsInSilent) r.runOnUiThread { vm.toggleSoundsInSilent() }; step(500)
    val fx = CamViewModel::class.java.getDeclaredField("fx").also { it.isAccessible = true }.get(vm); val log = StringBuilder("sounds on: ${vm.sounds}\n")
    val asked = ArrayList<Sfx>(); vm.heard = { asked += it }
    // Robolectric never lets a static track play: streaming ones stand in, so the app's own start and stop can be seen.
    fun stand() = android.media.AudioTrack.Builder().setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(22050).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
      .setTransferMode(android.media.AudioTrack.MODE_STREAM).setBufferSizeInBytes(8000).build()
    fun field(n: String) = SoundFx::class.java.getDeclaredField(n).also { it.isAccessible = true }.get(fx)
    fun playing() = (field("tracks") as Map<*, *>).filter { (k, v) -> (k as Sfx).name.startsWith("BOOT") && (v as android.media.AudioTrack).playState == 3 }.keys.map { "$it" } +
      listOfNotNull((field("ladderTrack") as android.media.AudioTrack?)?.takeIf { it.playState == 3 }?.let { "ladder" })
    for (t in IntroStyle.entries.drop(1)) { r.runOnUiThread { vm.pickTheme(t) }; step(900)
      for (climb in if (t == IntroStyle.GBA) listOf(true, false) else listOf(false)) {
        @Suppress("UNCHECKED_CAST") (field("tracks") as MutableMap<Sfx, android.media.AudioTrack>).let { m -> t.sound?.let { m[it] = stand() } }
        (field("tracks") as Map<*, *>).forEach { (k, v) -> if (k != t.sound) runCatching { (v as android.media.AudioTrack).stop() } }
        SoundFx::class.java.getDeclaredField("ladderTrack").also { it.isAccessible = true }.set(fx, if (climb) stand().also { it.play() } else null)
        r.runOnUiThread { vm.introOnce = t; vm.playIntro() }; var n = 0; asked.clear(); while (n++ < 200 && (if (climb) n < 5 else t.sound !in asked)) step(30)
        val before = playing(); val at = vm.introStartedAt?.let { android.os.SystemClock.uptimeMillis() - it }; back(); Thread.sleep(300); step(300); asked.clear(); log.append("$t ${if (climb) "while it climbs, " else ""}tapped at $at of ${t.ms}: before $before, after ${playing()}, intro gone ${vm.introStartedAt == null}\n")
        step(1500); r.runOnUiThread { vm.introOnce = null } }
      // Watched to the end: the chime is left alone.
      r.runOnUiThread { vm.introOnce = t; vm.playIntro() }; var k = 0; while (vm.introStartedAt != null && k++ < 200) step(50); log.append("$t watched to the end: still ringing ${playing()}\n"); r.runOnUiThread { vm.introOnce = null } }
    File(out, "introSkip.txt").writeText(log.toString()) }
  /** Buttons that delete are red in every look: Settings, Cartridge and the confirm window over it. */
  fun redButtons() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).commit()
    start("gbMode" to true); hit("Later")
    for ((t, dark) in listOf(IntroStyle.DMG to false, IntroStyle.SGB to false, IntroStyle.GBP to false, IntroStyle.CTR to false, IntroStyle.CTR to true)) {
      r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT); vm.wantPage = Page.SETTINGS; vm.openSettings(null) }; step(1200)
      r.runOnUiThread { vm.openSettings("CARTRIDGE") }; step(1000)
      repeat(2) { r.onAllNodes(isRoot()).onLast().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.2f, durationMillis = 300) }; step(700) }
      vm.message = null; got += "${t.label} settings" to front(); hit("Erase all save data…"); step(700); got += "${t.label} confirm" to front(); hit("Cancel"); step(700) }
    board("redButtons", 3, 10) }
  /** Every page of the app in one look ([t] null = Retro mode off): the main pages, the menu, an open photo, selecting, Settings. */
  fun tour(name: String, t: IntroStyle?, dark: Boolean = false) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet())
      .putString("ctrDark", if (dark) "DARK" else "LIGHT").putBoolean("songsUnlocked", true).putBoolean("stereoUnlocked", true).commit()
    many(12, "gbMode" to (t != null)); r.runOnUiThread { if (t != null) vm.pickTheme(t) }; step(1500); vm.message = null; step(300)
    fun shot(n: String) { vm.message = null; step(60); got += n to front() }
    fun up() { r.onAllNodes(isRoot()).onLast().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.25f, durationMillis = 300) }; step(700) }
    r.runOnUiThread { vm.addToLibrary(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(7)) }; step(4000)
    for (pg in Page.entries) { r.runOnUiThread { vm.wantPage = pg }; step(1500); shot(pg.name); if (pg != Page.SETTINGS) { up(); shot("${pg.name} 2") } }
    for (pg in listOf("LOOK", "SOUND", "EFFECTS", "CARTRIDGE", "PRINTERS", "EXTRAS", "ABOUT")) { r.runOnUiThread { vm.openSettings(pg) }; step(1000); shot("set $pg"); up(); shot("set $pg 2"); r.runOnUiThread { vm.openSettings(null) }; step(700) }
    board("tour$name", 2, 13) }
  fun tourPlain() = tour("Plain", null)
  fun tourDMG() = tour("DMG", IntroStyle.DMG)
  fun tourGBC() = tour("GBC", IntroStyle.GBC)
  fun tourGBA() = tour("GBA", IntroStyle.GBA)
  fun tourSGB() = tour("SGB", IntroStyle.SGB)
  fun tourGBP() = tour("GBP", IntroStyle.GBP)
  fun tourCTR() = tour("CTR", IntroStyle.CTR)
  fun tourCTRdark() = tour("CTRdark", IntroStyle.CTR, dark = true)
  fun surveyDMG() = survey(IntroStyle.DMG)
  fun surveyGBC() = survey(IntroStyle.GBC)
  fun surveyGBA() = survey(IntroStyle.GBA)
  fun surveySGB() = survey(IntroStyle.SGB)
  fun surveyGBP() = survey(IntroStyle.GBP)
  fun surveyCTR() = survey(IntroStyle.CTR)
  fun surveyCTRdark() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("ctrDark", "DARK").commit(); survey(IntroStyle.CTR) }
  fun bitsShred(t: IntroStyle) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(t); vm.pickSendLook(SendLook.BITS); vm.pickDeleteLook(DeleteLook.SHRED) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ps.take(2), move = false) } }; for (k in 1..5) { step(130); got += "bits ${k * 130}" to front() }; step(3000); vm.message = null
    r.runOnUiThread { vm.previewDelete(ps[4].index) }; for (k in 1..3) { step(260); got += "shred ${k * 260}" to front() }; step(2000)
    board("bitsShred${t.name}", 2, 8) }
  fun bitsCTR() = bitsShred(IntroStyle.CTR)
  fun bitsDMG() = bitsShred(IntroStyle.DMG)
  /** 3DS: the styles the survey doesn't show (dark page, so the light parts stand out). */
  fun surveyCTR2() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val list = listOf<Pair<String, () -> Unit>>(
      "phone" to { vm.pickSaveStyle(SaveStyle.PHONE); vm.previewSave() }, "book" to { vm.pickSaveStyle(SaveStyle.BOOK); vm.previewSave() }, "drop" to { vm.pickSaveStyle(SaveStyle.DROP); vm.previewSave() },
      "vacuum" to { vm.pickSendLook(SendLook.VACUUM); vm.previewSend() }, "bits" to { vm.pickSendLook(SendLook.BITS); vm.previewSend() },
      "share" to { kotlinx.coroutines.MainScope().launch { vm.playExtra(Extra.Kind.POST, ps.take(2)) } }, "film" to { kotlinx.coroutines.MainScope().launch { vm.playExtra(Extra.Kind.FILM, ps) } },
      "shred" to { vm.pickDeleteLook(DeleteLook.SHRED); vm.previewDelete(ps[4].index) }, "explode" to { vm.pickDeleteLook(DeleteLook.EXPLODE); vm.previewDelete(ps[4].index) })
    for ((n, f) in list) { r.runOnUiThread { f() }; step(250); got += "$n 250" to front(); step(350); got += "$n 600" to front(); step(400); got += "$n 1000" to front(); step(3000); vm.message = null; vm.undoOffer = null; step(300) }
    board("surveyCTR2", 3, 9) }
  /** Player: glass cubes at set turns (a photo on the front), then photos turning into them: sent as Blocks, broken, flying in, copied. */
  /** Player: the slider's cube rolling square by square to a value far off (as when the finger lands there). */
  fun playerSlider() { start(); val v = androidx.compose.runtime.mutableFloatStateOf(0f)
    r.runOnUiThread { act.setContent { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF050818)).padding(24.dp)) {
      with(PlayerLook) { CubeSlider(v.floatValue, { v.floatValue = it }, 0f..1f, 0) } } } }
    step(300); r.runOnUiThread { v.floatValue = 0.8f }; for (k in 0 until 8) { step(35); got += "roll ${k + 1}" to front() }; step(1500); got += "still" to front()
    r.runOnUiThread { v.floatValue = 0.45f }; for (k in 0 until 5) { step(32); got += "back ${k + 1}" to front() }; step(1500); got += "still 2" to front()
    got.replaceAll { (n, b) -> n to Bitmap.createBitmap(b, 0, 0, b.width, b.height / 12) }; board("playerSlider", 2, 3) }
  fun glassCubes() { start(); val pic = PhotoRenderer.render(photos[0], vm.palette).asImageBitmap()
    r.runOnUiThread { act.setContent { androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF050818))) {
      val turns = listOf(0f to 0f, 0f to 0.5f, 0.4f to 0.6f, 0.9f to 1.2f, 1.6f to 2.2f, -0.5f to -0.8f, 2.5f to 0.3f, 0.2f to 3.1f, 3f to 3f)
      turns.forEachIndexed { k, (a, b) -> drawGlassCube(pic, 0, 0, pic.width, pic.height, androidx.compose.ui.geometry.Offset(size.width * (0.2f + 0.3f * (k % 3)), size.height * (0.15f + 0.22f * (k / 3))), 220f, 192f, a, b, 1f)
        drawGlassBit(pic, 32 * (k % 4), 28 * (k / 4 % 4), 32, 28, androidx.compose.ui.geometry.Offset(size.width * (0.08f + 0.1f * k), size.height * 0.8f), 70f, 61f, 1f, k * 0.45f) } } } }
    step(300); got += "cubes" to front(); board("glassCubes", 2, 1) }
  fun playerBits() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun peek(name: String, ms: Long) { step(ms); got += name to front() }
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP); vm.pickSendLook(SendLook.BITS); vm.pickSaveStyle(SaveStyle.FOLDER) }; step(1200); vm.message = null
    r.runOnUiThread { vm.deletePhotos(vm.save!!.photos.filter { !it.empty }.take(1)) }; step(3000); r.runOnUiThread { vm.toggleShowDeleted() }; step(800); vm.message = null
    r.runOnUiThread { vm.forgetPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)) }; for (k in 1..4) peek("break $k", 110); step(3000); vm.message = null
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(1), move = false) } }; for (k in 1..4) peek("send $k", 200); step(3000)
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, vm.save!!.photos.filter { !it.deleted && !it.empty }.drop(2).take(2)) } }; for (k in 1..6) peek("copy $k", 140); step(3000)
    vm.live = null; readIn(LoadEffect.FLY, 6); for (k in 1..4) peek("fly $k", 160); board("playerBits", 3, 6) }
  /** The Songs page in the Super and Player themes, with kept songs and the music bar. */
  fun songsThemes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (theme in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.GBA)) { start("nosave" to true); hit("Later"); r.runOnUiThread { vm.pickTheme(theme) }; step(2500); vm.message = null
      var sav = LsdjSave.empty(ByteArray(LsdjSave.SONG).also { for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { it[m] = 'r'.code.toByte(); it[m + 1] = 'b'.code.toByte() } })
      listOf("FIRST", "SUNRISE", "BOSSFITE").forEachIndexed { i, n -> val song = sav.working().song.copyOf(); val rnd = java.util.Random(i.toLong()); repeat(6000 + 4000 * i) { song[rnd.nextInt(0x1E00)] = rnd.nextInt(256).toByte() }
        sav = sav.with(LsdjSave.SongFile(n, i * 7, song))!!.first }
      r.runOnUiThread { vm.openSongsFile(android.net.Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.runOnUiThread { vm.keepSongs(vm.lsdj!!.songs.map { vm.lsdj!!.file(it.slot) }) }; for (k in 1..30) { Thread.sleep(100); step(100); if (vm.keptSongs.size == 3) break }; vm.message = null; step(1200)
      snap("songs $theme"); vm.keptSongs.forEach { it.file.delete() } }
    board("songsThemes", 3, 3) }
  /** Mosaic and Fade (4 and 16 steps) drawn straight from drawTurn on two made-up pages, every 1/12 of the way. */
  fun pageLooks() {
    val w = 270; val h = 480
    fun page(seed: Int): androidx.compose.ui.graphics.ImageBitmap { val r = java.util.Random(seed.toLong()); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val c = android.graphics.Canvas(b); c.drawColor(if (seed == 1) 0xFFC8B8D8.toInt() else 0xFFE8F0D0.toInt()); val p = android.graphics.Paint()
      for (k in 0 until 18) { p.color = (0xFF000000 or r.nextInt(0xFFFFFF).toLong()).toInt(); c.drawRect(r.nextInt(w).toFloat(), r.nextInt(h).toFloat(), r.nextInt(w).toFloat(), r.nextInt(h).toFloat(), p) }
      p.color = 0xFF202020.toInt(); p.textSize = 28f; c.drawText(if (seed == 1) "CARTRIDGE" else "LIBRARY", 20f, 50f, p); return b.asImageBitmap() }
    val old = page(1); val new = page(2)
    val cases = listOf(Triple(PageLook.MOSAIC, 4, "mosaic"), Triple(PageLook.FADE, 4, "fade 4"), Triple(PageLook.FADE, 16, "fade 16"))
    val cols = 13; val sheet = Bitmap.createBitmap(cols * (w + 6), cases.size * (h + 6), Bitmap.Config.ARGB_8888); sheet.eraseColor(0xFF666666.toInt())
    cases.forEachIndexed { row, (look, steps, _) ->
      for (k in 0 until cols) { val t = k / (cols - 1f); val img = androidx.compose.ui.graphics.ImageBitmap(w, h)
        val turn = PageTurn(look, true, steps = steps, change = null)
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())) {
          // The live page under the overlay is the new one.
          drawImage(new); drawTurn(turn, old, androidx.compose.ui.graphics.Color(0xFFF8F8F8), androidx.compose.ui.graphics.Color(0xFF202020), 3f, t, new) }
        val px = IntArray(w * h); img.readPixels(px); sheet.setPixels(px, 0, w, k * (w + 6) + 3, row * (h + 6) + 3, w, h) } }
    File(out, "pageLooks.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
  /** Player: three photos and the rest empty blocks (free slots), then one deleted with Show deleted on. */
  fun playerEmpty() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(3); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(3000); vm.message = null; step(300); got += "empty" to front()
    board("playerEmpty", 1, 1) }
  /** Player: a send (copy, split, blocks one by one to the dock), a deleted block's cross, a save and a print. */
  fun playerSend() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun peek(name: String, ms: Long) { step(ms); got += name to front() }
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP); vm.pickSendLook(SendLook.BITS); vm.pickSaveStyle(SaveStyle.FOLDER) }; step(1200); vm.message = null
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(1), move = false) } }
    for ((k, ms) in listOf(150L, 250L, 200L, 300L, 300L, 300L).withIndex()) peek("send ${k + 1}", ms); step(3000)
    r.runOnUiThread { vm.deletePhotos(vm.save!!.photos.filter { !it.empty }.drop(4).take(1)) }; peek("stamp", 260); step(3000); r.runOnUiThread { vm.toggleShowDeleted() }; step(800); vm.message = null; snap("deleted")
    r.runOnUiThread { vm.previewPrint() }
    for (k in 1..4) peek("print $k", 260); step(3000)
    board("playerSend", 3, 4) }
  /** Player: a switch caught mid-roll (seen from above), then frames and borders in their glass blocks. */
  fun playerControls() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    withBorders(); vm.framesCame(fakeRom()); step(4000); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(800)
    hit("Settings"); step(900); hit("Look"); step(900); snap("rest")
    r.runOnUiThread { vm.toggleGbGrid() }
    for (k in 1..4) { step(60); snap("roll $k") }
    step(600); snap("done"); hit("Frames"); step(1500); snap("Frames"); hit("Menu", last = false); step(900); snap("menu"); back(); step(500)
    r.runOnUiThread { vm.message = "Couldn't read the cartridge." }; step(1200); snap("error")
    r.runOnUiThread { vm.message = null }; step(5000); r.runOnUiThread { vm.message = "Saved 9 photos." }; step(1000); snap("message")
    r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(600); r.runOnUiThread { vm.message = "Couldn't read the cartridge." }; step(1200); snap("Super error")
    board("playerControls", 2, 6) }
  /** 3DS: picked prints on the Cartridge, a picked frame in the frame row. */
  fun ctrPick() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; step(1500); vm.message = null; step(300)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }; hit(ps[1].title, long = true); hit(ps[2].title); step(900); snap("picked"); hit("Cancel"); step(400)
    scen.close(); withBorders(); vm.framesCame(fakeRom()); step(5000); vm.message = null; hit("Frames"); step(1500); snap("frames"); r.runOnUiThread { vm.pickCtrDark(CtrDark.DARK) }; step(900); snap("frames dark"); board("ctrPick", 2, 3) }
  /** Every kind of pop-up in one look: a question, a warning, a layout of its own, a photo, name field, the border editor. */
  private fun windows(t: IntroStyle?) { withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t) }; step(1500); vm.message = null; step(300); val n = t?.name ?: "plain"; val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    r.runOnUiThread { vm.askSaveAll(ps.take(3)) }; step(900); snap("$n save"); back(); step(700)
    hit(photos[1].title, long = true); hit("Delete"); snap("$n delete"); back(); step(700); hit("Cancel")
    r.runOnUiThread { vm.merging = ps.take(3) }; step(1200); snap("$n merge"); back(); step(700)
    hit(photos[1].title); step(700); snap("$n viewer"); hit("Print"); step(700); snap("$n print"); back(); step(700); back(); step(700)
    r.runOnUiThread { vm.wantPage = Page.FRAMES }; step(2500); hit("Edit MADE UP GAME"); snap("$n name field"); hit("My border"); step(700); snap("$n border editor"); board("windows$n", 3, 7) }
  /** What [windows] leaves out: the bar for picked photos, combine, animation, a photo with its palettes and frames, share. */
  private fun moreWindows(name: String, t: IntroStyle?, dark: Boolean = false) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT) }; step(1500); vm.message = null; step(300)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    // The Game Boy looks fold palettes and frames open under a photo; the others have them in a menu (scene of its own).
    val menus = t in listOf(null, IntroStyle.GBP, IntroStyle.CTR)
    hit(photos[0].title, long = true); hit(photos[1].title); hit(photos[2].title); step(400); snap("selected"); hit("Combine colors"); step(1200); snap("combine"); back(); step(600)
    hit("Merge…"); step(900); hit("Animation"); step(700); snap("animation"); back(); step(600); hit("Cancel"); step(400)
    hit(photos[1].title); step(700); snap("viewer"); if (!menus) { hit("Palette"); snap("palettes"); hit("Frame"); snap("frame") }
    r.onAllNodes(isRoot()).onLast().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f, durationMillis = 300) }; step(700); snap("viewer down"); back(); step(500)
    hit("Share all"); step(700); snap("share")
    board("more$name", 3, 6) }
  fun moreWinPlain() = moreWindows("WinPlain", null)
  fun moreWinDMG() = moreWindows("WinDMG", IntroStyle.DMG)
  fun moreWinGBC() = moreWindows("WinGBC", IntroStyle.GBC)
  fun moreWinGBA() = moreWindows("WinGBA", IntroStyle.GBA)
  fun moreWinSGB() = moreWindows("WinSGB", IntroStyle.SGB)
  fun moreWinGBP() = moreWindows("WinGBP", IntroStyle.GBP)
  fun moreWinCTR() = moreWindows("WinCTR", IntroStyle.CTR)
  fun moreWinCTRdark() = moreWindows("WinCTRdark", IntroStyle.CTR, true)
  fun windowsGBC() = windows(IntroStyle.GBC)
  fun windowsSGB() = windows(IntroStyle.SGB)
  fun windowsPlain() = windows(null)
  fun windowsDMG() = windows(IntroStyle.DMG)
  fun windowsGBA() = windows(IntroStyle.GBA)
  fun windowsGBP() = windows(IntroStyle.GBP)
  fun windowsCTR() = windows(IntroStyle.CTR)
  /** Picking is one thing everywhere: photos and frames in each look, All turning into None. */
  private fun picking(t: IntroStyle?) { withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t) }; step(1500); vm.message = null; step(300); val n = t?.name ?: "plain"
    hit(photos[1].title, long = true); snap("$n photo"); hit("All"); snap("$n all"); hit("None"); snap("$n none")
    r.runOnUiThread { vm.wantPage = Page.FRAMES }; step(2500); hit("MADE UP GAME", long = true); hit("MADE UP GAME 2"); snap("$n frames"); hit("All"); snap("$n frames all"); board("picking$n", 3, 5) }
  fun pickingPlain() = picking(null)
  fun pickingDMG() = picking(IntroStyle.DMG)
  fun pickingGBP() = picking(IntroStyle.GBP)
  fun pickingCTR() = picking(IntroStyle.CTR)
  /** 3DS light to dark and back, on Settings and on Frames: every part follows at once. */
  fun ctrSwitch() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.LIGHT) }; step(2500); vm.message = null; step(300); val log = StringBuilder()
    for (p in listOf("Settings", "Frames")) { hit(p); step(1500); if (p == "Settings") hit("Look")
      for (d in listOf(CtrDark.DARK, CtrDark.LIGHT)) { r.runOnUiThread { vm.pickCtrDark(d) }; for (ms in listOf(100L, 800L, 2500L)) { step(ms); got += "$p $d +$ms" to front(); log.append("$p $d +$ms dark=${CtrLook.dark}\n") } } }
    File(out, "ctrSwitch.txt").writeText(log.toString()); board("ctrSwitch", 3, 6) }
  /** 3DS motion, frame by frame: the start-up going and the app building up after it, a page change, a question coming and going, a menu, a pressed button; its sounds' levels. */
  fun ctrMoves() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.DARK) }; step(2500); vm.message = null; step(300)
    fun run(name: String, n: Int, ms: Long) = repeat(n) { step(ms); got += "$name ${(it + 1) * ms}" to front() }
    r.runOnUiThread { vm.introOnce = IntroStyle.CTR; vm.playIntro() }; for (k in 0..120) { step(50); if (vm.buildT == 0L) break }; run("intro goes", 6, 110); run("builds", 6, 160); step(2500)
    now("Library"); run("page", 12, 45); step(1500); now("Cartridge"); run("back", 12, 45); step(2500)
    r.runOnUiThread { vm.askSaveAll(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(3)) }; run("question", 6, 45); step(900); back0(); run("goes", 6, 32); step(600)
    board("ctrMoves", 3, 12)
    fun peak(p: ShortArray) = p.maxOf { kotlin.math.abs(it.toInt()) }
    File(out, "ctrMoves.txt").writeText("build ${peak(CtrSounds.build(7))} boot ${peak(CtrSounds.boot())}\n"); File(out, "ctrBuild.wav").writeBytes(GbApu.wav(CtrSounds.build(7), PlayerSounds.RATE)) }
  private fun back0() { val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }; r.runOnUiThread { if (d is androidx.activity.ComponentDialog) d.onBackPressedDispatcher.onBackPressed() else act.onBackPressedDispatcher.onBackPressed() } }
  /** The 3DS theme: Cartridge, Library, a photo, the dock's menu, Settings, DS photos. */
  fun ctrTheme() = ctrPages("ctrTheme", CtrDark.LIGHT)
  fun ctrDark() = ctrPages("ctrDark", CtrDark.DARK)
  /** The page's squares a second and a half apart through one step, light then dark. */
  fun ctrWall() { start("nosave" to true); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.LIGHT) }; step(900); vm.message = null
    for (d in listOf(CtrDark.LIGHT, CtrDark.DARK)) { r.runOnUiThread { vm.pickCtrDark(d); act.setContent { CtrLook.dark = d == CtrDark.DARK; CtrControls.Backdrop(Page.SETTINGS, true) } }; step(300)
      for (k in 0 until 5) { snap("$d ${k * 2.5} s"); step(2500) } }
    board("ctrWall", 3, 5) }
  private fun ctrPages(name: String, look: CtrDark) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(look) }; step(1200); vm.message = null; snap("cartridge")
    hit(photos[0].title, last = false); step(900); snap("viewer"); back(); step(600)
    hit("Menu"); step(600); snap("menu"); back(); step(400)
    hit("Settings"); step(800); snap("settings"); hit("Look"); step(700); snap("look"); back(); step(400); hit("Sound & feel"); step(500); snap("sound"); back(); back(); step(400)
    hit("Library"); step(800); snap("library"); step(3000); snap("library 3 s on"); hit("Camera"); step(800); snap("camera"); board(name, 3, 5) }
  /** The camera's symbols as stamps, from the owner's camera.gb next to the output folder (never in the repo). */
  fun camSymbols() { val rom = File(out, "../camera.gb").readBytes(); fun bank(n: Int) = rom.copyOfRange(n * 0x4000, (n + 1) * 0x4000)
    val pics = CartPics.find(bank(CartStamps.BANK) + bank(CartStamps.BANK + 1)); println("PICS ${pics.size}")
    val l = pics + CartSymbols.find(bank(CartSymbols.BANK))
    println("SYMBOLS ${l.size}"); val bm = Bitmap.createBitmap(16 * 36, ((l.size + 15) / 16) * 36, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    l.forEachIndexed { k, st -> for (i in st.px.indices) if (st.px[i] >= 0) bm.setPixel(k % 16 * 36 + 2 + i % st.w, k / 16 * 36 + 2 + i / st.w, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[st.px[i]]) }
    File(out, "camSymbols.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 3, bm.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Photo!'s fonts ([VwfFont]) from photo.gbc next to the output folder (never in the repo), a line of text in each. */
  fun photoFonts() { val f = File(out, "../photo.gbc"); if (!f.exists()) { println("PHOTOFONTS no rom"); return }
    val rom = f.readBytes(); val fonts = (1 until minOf(rom.size / 0x4000, 16)).flatMap { VwfFont.find(rom.copyOfRange(it * 0x4000, (it + 1) * 0x4000)) }
    println("PHOTOFONTS ${fonts.size} ${fonts.map { VwfFont.glyphs(it)?.size }}")
    val lines = listOf("Hello, Photo! 0123456789", "The quick brown fox jumps.", "ÀÉÎÕÜ àéîõü ß ñ ¿?")
    val stamps = fonts.mapNotNull { VwfFont.glyphs(it) }.flatMap { g -> lines.mapNotNull { Draw.textStamp(it, 3, false, g) } } +
      fonts.firstOrNull()?.let { VwfFont.icons(it) }.orEmpty().also { println("PHOTOICONS ${it.size}") }.chunked(16).map { row ->
        val w = row.sumOf { it.w + 3 }; Draw.Stamp(w, 8, IntArray(w * 8) { i -> var x = i % w; var r = -1
          for (st in row) { if (x < st.w) { r = st.px[(i / w) * st.w + x]; break }; x -= st.w + 3; if (x < 0) break }; r }) }
    val bm = Bitmap.createBitmap(200, stamps.size * 12 + 4, Bitmap.Config.ARGB_8888); bm.eraseColor(-1)
    stamps.forEachIndexed { k, st -> for (i in st.px.indices) if (st.px[i] >= 0 && 2 + i % st.w < 200) bm.setPixel(2 + i % st.w, 2 + k * 12 + i / st.w, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[st.px[i]]) }
    File(out, "photoFonts.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 4, bm.height * 4, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
    // My border in each font (and GBCam's), as the viewer draws it.
    val named = fonts.mapIndexedNotNull { k, d -> VwfFont.glyphs(d)?.let { (if (k == 0) "Photo!" else "Photo! ${k + 1}") to it } }
    LetterFonts.byName = named.toMap()
    val borders = (listOf("") + named.map { it.first }).map { n -> PhotoRenderer.madeFrame(FrameSpec(border = 1, top = "Hello, Photo! ❤️", bottom = "Summer 1998 ☀️", font = n), Palettes.builtIn[0]) }
    val sheet = Bitmap.createBitmap(borders.size * 164, 144, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(sheet)
    borders.forEachIndexed { i, b -> c.drawBitmap(b, i * 164f, 0f, null) }
    File(out, "photoBorders.png").outputStream().use { Bitmap.createScaledBitmap(sheet, sheet.width * 3, sheet.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** The camera's own pictures ([CartAlbum]) of each camera ROM next to the output folder (never in the repo). */
  fun camAlbum() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }
    val all = roms.flatMap { f -> val rom = f.readBytes(); CartAlbum.find { n -> rom.copyOfRange(n * 0x4000, (n + 1) * 0x4000) }.also { println("ALBUM ${f.name} ${it.size}") } }
    val bm = Bitmap.createBitmap(8 * 132, ((all.size + 7) / 8) * 116, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    all.forEachIndexed { k, px -> for (i in px.indices) bm.setPixel(k % 8 * 132 + i % 128, k / 8 * 116 + i / 128, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[px[i].toInt()]) }
    File(out, "camAlbum.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** The frames of each camera ROM next to the output folder (camera.gb, pocket.gb; never in the repo), one sheet. */
  fun camFrames() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }
    val all = roms.flatMap { f -> val rom = f.readBytes(); val two = rom.copyOfRange(CartFrames.FIRST_BANK * 0x4000, (CartFrames.FIRST_BANK + 2) * 0x4000)
      (0 until CartFrames.COUNT).mapNotNull { CartFrames.decode(two, it) }.also { println("FRAMES ${f.name} ${it.size}") } }
    val bm = Bitmap.createBitmap(6 * 164, ((all.size + 5) / 6) * 148, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    all.forEachIndexed { k, sh -> for (i in sh.indices) if (sh[i] >= 0) bm.setPixel(k % 6 * 164 + i % 160, k / 6 * 148 + i / 160, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[sh[i]]) }
    File(out, "camFrames.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Common emoji as pixel art ([EmojiPixels]) at 16 and 14 px, and in a My border band, to judge them. */
  fun emojiSheet() { val list = "😀😂😍😎😭😡👍👋🙏❤️💔⭐🔥🌈☀️🌙⚡❄️🌸🍀🐱🐶🐟🐸🦆🍕🍔🍰🍓☕🎂🎉🎈🎁🎮📷🎵💡🔒✈️🚗🏠⚽👻💀👾🤖".let { EmojiPixels.graphemes(it) }
    val pal = intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())
    val bm = Bitmap.createBitmap(12 * 40, ((list.size + 11) / 12) * 40 * 2, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    for ((row, n) in listOf(0 to 16, 1 to 14)) list.forEachIndexed { k, g -> EmojiPixels.render(g, n)?.let { e -> for (i in e.indices) if (e[i] >= 0)
      bm.setPixel(k % 12 * 40 + 4 + i % n, (row * ((list.size + 11) / 12) + k / 12) * 40 + 4 + i / n, pal[e[i]]) } }
    println("EMOJI drawn ${list.count { EmojiPixels.render(it, 16) != null }} of ${list.size}")
    File(out, "emojiSheet.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 3, bm.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun ctrIntro() { start("nosave" to true, "introOn" to true, "intro" to "CTR", "theme" to "CTR"); r.runOnUiThread { vm.playIntro() }; sheet("ctrIntro", 30, 150, 6, k = 2) }
  fun ctrSounds() { val all = Sfx.entries.filter { it.name.startsWith("BOOT").not() }.mapNotNull { CtrSounds.sound(it) } + listOf(CtrSounds.boot())
    val gap = ShortArray(PlayerSounds.RATE / 3 * 2); val pcm = all.flatMap { it.toList() + gap.toList() }
    val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(PlayerSounds.RATE).putInt(PlayerSounds.RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { b.putShort(it) }; File(out, "ctrSounds.wav").writeBytes(b.array()) }
  fun consoleDocks() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(500); snap("Super")
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(500); snap("Player"); hit("Settings"); step(900); snap("Player settings"); hit("Look"); step(700); snap("Player look"); board("consoleDocks", 2, 4) }
}
