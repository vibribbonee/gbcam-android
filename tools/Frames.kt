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
/**
 * Draws the app without a phone: each function here is a scene that ends in a picture (frames next to each other).
 * Run with tools/frames.sh; not part of the app or its tests. The photos are made up in code.
 */
abstract class AnimBase {
  @get:Rule val r = createEmptyComposeRule()
  var tag = ""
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
    val e = app.getSharedPreferences("settings", 0).edit()
    (listOf<Pair<String, Any>>("gbMode" to true, "gbSounds" to false, "gbGrid" to false, "introOn" to false, "intro" to "OFF", "plainIntro" to false, "backupEffect" to -2) + p).forEach { (k, v) -> when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is String -> e.putString(k, v) } }; e.commit()
    ActivityScenario.launch(MainActivity::class.java).onActivity { act = it }
    vm = ViewModelProvider(act)[CamViewModel::class.java]; vm.introStartedAt = null;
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
    snap(); menu("Library"); snap(); menu("Camera"); snap(); menu("Tracker"); snap(); menu("Settings"); snap()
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
  fun mergePlain() { start("gbMode" to false); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600); pop("mergePlain") }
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
}
