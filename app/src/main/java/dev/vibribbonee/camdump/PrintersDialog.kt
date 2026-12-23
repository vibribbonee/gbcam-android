package dev.vibribbonee.camdump

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PrintersDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { vm.sfx(Sfx.OPEN) }
    DisposableEffect(Unit) { vm.startDiscovery(); onDispose { vm.stopDiscovery() } }
    var manualHost by remember { mutableStateOf("") }
    var manualModel by remember { mutableStateOf(PrinterModel.QL) }
    var byAddress by remember { mutableStateOf(false) }
    // Removed while this is open, with where each was: Undo puts it back, calibration and all.
    var removed by remember { mutableStateOf(listOf<Pair<SavedPrinter, Int>>()) }
    val focus = LocalFocusManager.current
    AppDialog(
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text("Printers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isNotEmpty()) {
                    vm.printers.forEach { p -> key(p.id) { PrinterCard(vm, p) { removed = removed + (p to vm.removePrinter(p)) } } }
                }
                removed.filter { (p, _) -> vm.printers.none { it.id == p.id || it.samePlace(p) } }.forEach { gone ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${gone.first.model.label} removed.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        AppTextButton(shape = btnShape(), onClick = { vm.putBackPrinter(gone.first, gone.second); removed = removed - gone }) { Text("Undo") }
                    }
                }
                val context = LocalContext.current
                var usbList by remember { mutableStateOf(UsbPrinter.connected(context)) }
                LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); usbList = UsbPrinter.connected(context) } }
                val freshUsb = usbList.filter { (d, _) -> vm.printers.none { it.serviceName == UsbPrinter.key(d) } }
                if (freshUsb.isNotEmpty()) {
                    Text("Plugged in by USB", style = MaterialTheme.typography.titleSmall)
                    freshUsb.forEach { (d, m) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m?.label ?: UsbPrinter.name(d))
                                Text(if (m == null) "Unknown printer" else "USB", style = MaterialTheme.typography.bodySmall)
                            }
                            m?.let { model ->
                                AppButton(shape = btnShape(), onClick = { vm.addPrinter(SavedPrinter(model, UsbPrinter.key(d), "usb", 0, model.media.first().id)) }) { Text("Add") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                Text("On this Wi-Fi", style = MaterialTheme.typography.titleSmall)
                val fresh = vm.found.filter { f -> vm.printers.none { it.serviceName == f.serviceName || !it.isUsb && it.host == f.host && it.port == f.port } }
                // Looking (20 s), then what it found, or none and a way to look again.
                if (vm.discovering) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(80.dp)) { PxProgress(null) }
                    Text("Looking for printers…", style = MaterialTheme.typography.bodySmall)
                } else if (fresh.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (vm.found.isEmpty()) "None found." else "No other printers.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); vm.startDiscovery() }) { Text("Look again") }
                }
                fresh.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.model?.label ?: f.serviceName)
                            Text(if (f.model == null) "Unknown printer" else f.host, style = MaterialTheme.typography.bodySmall)
                        }
                        f.model?.let { m ->
                            AppButton(shape = btnShape(), onClick = { vm.addPrinter(SavedPrinter(m, f.serviceName, f.host, f.port, m.media.first().id)) }) { Text("Add") }
                        }
                    }
                }
                HorizontalDivider()
                // Rarely needed (a printer the Wi-Fi search can't see): one button until asked for.
                if (!byAddress) AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); byAddress = true }) { Text("Add by address…") }
                else {
                Text("Add by address", style = MaterialTheme.typography.titleSmall)
                ChipRow {
                    PrinterModel.entries.forEach { m -> PxChip(manualModel == m, { manualModel = m }, { Text(m.short) }) }
                }
                AppTextField(
                    manualHost, { manualHost = it.trim() }, label = { Text("IP address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = manualHost.isNotBlank(), onClick = {
                    val (h, port) = manualHost.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 9100) }
                    vm.addPrinter(SavedPrinter(manualModel, null, h, port, manualModel.media.first().id)); manualHost = ""; byAddress = false
                }) { Text("Add printer") }
                }
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Done") } },
    )
}


/** One saved printer: how it's reached, the paper in it, its speed and its calibration. */
@Composable
private fun PrinterCard(vm: CamViewModel, p: SavedPrinter, onRemove: () -> Unit) = AppCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var paper by remember { mutableStateOf(false) }
        var tuning by remember { mutableStateOf(false) }
        val speed = remember(vm.printScaleTick, p) { vm.printSpeed(p) }
        val scale = remember(vm.printScaleTick, p) { vm.printScale(p) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.model.label, style = MaterialTheme.typography.titleSmall)
                Text(when { p.isUsb -> "USB"; p.serviceName != null -> "Wi-Fi"; else -> "${p.host}:${p.port}" }, style = MaterialTheme.typography.bodySmall)
            }
            AppTextButton(shape = btnShape(), onClick = onRemove) { Text("Remove") }
        }
        @Composable fun line(name: String, value: String, button: String, onClick: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.bodySmall); Text(value, style = MaterialTheme.typography.bodyMedium) }
            AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); onClick() }) { Text(button) }
        }
        line(if (p.media is PtTape) "Tape" else "Paper", p.media.label, if (paper) "Done" else "Change") { paper = !paper }
        if (paper) ChipRow { p.model.media.forEach { m -> PxChip(m.id == p.media.id, { vm.sfx(Sfx.CLICK); vm.savePrinter(p.copy(mediaId = m.id)); paper = false }, { Text(m.label) }) } }
        // Slow is cleaner; each speed has its own calibration.
        if (p.model.speeds.isNotEmpty()) {
            Text("Speed", style = MaterialTheme.typography.bodySmall)
            ChipRow { p.model.speeds.forEach { s -> PxChip(speed == s, { vm.pickPrintSpeed(p, s) }, { Text(s.label) }) } }
        }
        line("Calibration", if (scale == 1.0) "Not calibrated" else "Calibrated", if (tuning) "Done" else "Calibrate") { tuning = !tuning }
        if (tuning) PrinterCalibrate(vm, p, scale)
    }
}

/**
 * Calibrate one saved printer: lighter or darker by hand, seen at once and nothing printed. Or from a strip with five
 * numbered rows, printed when asked: the row that looks right, or a photo of it ([StripPhoto]). Kept for this printer,
 * its paper and its speed (`printScale`).
 */
@Composable
private fun PrinterCalibrate(vm: CamViewModel, p: SavedPrinter, scale: Double) {
    val context = LocalContext.current; val idle = vm.busy == null && !vm.readingStrip
    val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p, vm.printScaleTick, vm.printDarkness, vm.lookKey) {
        value = withContext(Dispatchers.Default) { dotsBitmap(vm.printPreview(vm.effectPhoto, p.media, vm.printScale(p)), ThermalProfile.of(p.model)) }
    }
    preview?.let { Box(Modifier.fillMaxWidth().background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline).padding(6.dp), contentAlignment = Alignment.Center) {
        ZoomImage(it, "Print preview. Pinch or double-tap to zoom.", Modifier.fillMaxWidth(0.7f).aspectRatio(it.width.toFloat() / it.height)) } }
    Nudge("Darker", PrintJobs.nudgeOf(scale), -PrintJobs.NUDGES..PrintJobs.NUDGES) { vm.sfx(Sfx.CLICK); vm.setPrintScale(p, PrintJobs.nudged(it)) }
    // The strip printed last, with this paper and speed.
    val strip = remember(vm.printScaleTick, p) { vm.lastStrip(p) }
    ChipRow {
        PxChip(false, { vm.sfx(Sfx.CLICK); vm.printCalibration(p) }, { Text(if (strip == null) "Print test strip" else "Print again") }, icon = Icons.Default.Print, enabled = idle)
        if (scale != 1.0) PxChip(false, { vm.sfx(Sfx.CLICK); vm.setPrintScale(p, 1.0) }, { Text("Reset") })
    }
    if (strip == null) return
    // Its photo: taken now, or one from the phone. A tape's strip is too long for one.
    if (p.media !is PtTape) {
        val shot = remember { java.io.File(context.cacheDir, "share").apply { mkdirs() }.let { java.io.File(it, "strip.jpg") } }
        val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) vm.readStrip(p, android.net.Uri.fromFile(shot)) }
        val open = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> u?.let { vm.readStrip(p, it) } }
        fun go() { runCatching { take.launch(Storage.uriOf(context, shot)) }.onFailure { vm.sfx(Sfx.ERROR); vm.message = "No camera app found." } }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() else { vm.sfx(Sfx.ERROR); vm.message = "Needs camera permission." } }
        Text("Let GBCam look at the strip, flat and with all four corners in the photo.", style = MaterialTheme.typography.bodySmall)
        ChipRow {
            PxChip(false, { vm.sfx(Sfx.CLICK)
                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) go()
                else ask.launch(android.Manifest.permission.CAMERA) }, { Text("Take photo") }, icon = Icons.Default.PhotoCamera, enabled = idle)
            PxChip(false, { vm.sfx(Sfx.CLICK); open.launch("image/*") }, { Text("Open photo…") }, icon = Icons.Default.Image, enabled = idle)
        }
        if (vm.readingStrip) PxProgress(null)
        vm.stripSeen?.takeIf { it.of == p.id && it.scales == strip }?.let { seen ->
            Image(seen.picture, "Your strip", Modifier.fillMaxWidth().aspectRatio(seen.picture.width.toFloat() / seen.picture.height).noGrid(), filterQuality = FilterQuality.Low)
            val at = PrintJobs.nudgeOf(seen.best.scale)
            when (seen.best.off) {
                1 -> Text("Every row is too light.", style = MaterialTheme.typography.bodyMedium)
                -1 -> Text("Every row is too dark.", style = MaterialTheme.typography.bodyMedium)
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (PrintJobs.nudgeOf(scale) == at) "Set to the best for your printer: $at." else "Best for your printer: $at.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (PrintJobs.nudgeOf(scale) != at) AppButton(shape = btnShape(), onClick = { vm.setPrintScale(p, PrintJobs.nudged(at)); vm.sfx(Sfx.SAVED) }) { Text("Use $at") }
                }
            }
        }
    }
    Text("Or pick the row that looks right", style = MaterialTheme.typography.bodySmall)
    // The four boxes as they should come out, and the two ways it goes wrong.
    ShadeBoxes("Good", listOf(0xFFF4F2EC, 0xFFB4B2AE, 0xFF6C6A6A, 0xFF201E20), good = true)
    ShadeBoxes("Too light", listOf(0xFFF4F2EC, 0xFFEAE8E2, 0xFFB0AEAA, 0xFF504E50), good = false)
    ShadeBoxes("Too dark", listOf(0xFFF4F2EC, 0xFF7A7878, 0xFF2C2A2C, 0xFF201E20), good = false)
    ChipRow { strip.forEachIndexed { i, sc -> PxChip(PrintJobs.nudgeOf(sc) == PrintJobs.nudgeOf(scale), { vm.setPrintScale(p, sc); vm.sfx(Sfx.SAVED) }, { Text("${i + 1}") }) } }
    Text("None right? Print another strip:", style = MaterialTheme.typography.bodySmall)
    ChipRow {
        PxChip(false, { vm.printCalibration(p, PrintJobs.calibrateNext(strip, darker = true)) }, { Text("Darker") }, icon = Icons.Default.Print, enabled = idle)
        PxChip(false, { vm.printCalibration(p, PrintJobs.calibrateNext(strip, darker = false)) }, { Text("Lighter") }, icon = Icons.Default.Print, enabled = idle)
    }
}

/** A calibration row drawn as it comes out of the printer: four boxes on thermal paper, with what it means. */
@Composable
private fun ShadeBoxes(label: String, shades: List<Long>, good: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.Canvas(Modifier.width(112.dp).height(28.dp).noGrid()
            .border(if (good) 2.dp else 1.dp, if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)) {
            drawRect(Color(shades[0]))
            val gap = size.height * 0.16f; val bw = (size.width - gap * 5) / 4; val bh = size.height - gap * 2
            shades.forEachIndexed { i, c ->
                val at = Offset(gap + i * (bw + gap), gap)
                drawRect(Color(c), at, androidx.compose.ui.geometry.Size(bw, bh))
                // The white box is a line around paper, as on the strip.
                if (i == 0) drawRect(Color(shades[3]), at, androidx.compose.ui.geometry.Size(bw, bh), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}
