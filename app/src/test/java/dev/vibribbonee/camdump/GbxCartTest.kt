package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Runs GbxCart and CameraCart against a fake GBxCart RW that answers like the real one
 * (firmware info as captured from a v1.4a reader running L16).
 */
class GbxCartTest {

    /** A pretend reader with a Game Boy Camera in it. */
    private class FakeReader(
        val sendsBootByte: Boolean = false,
        /** Number of chunk reads that lose bytes on the way back. */
        var lossyReads: Int = 0,
        /** The speed it answers at (a GBFlash or Joey Jr runs at 2 Mbaud); anything sent at another speed is lost. */
        val speed: Int = 1_000_000,
        /** A Joey Jr: says hello to 55 AA and only takes the firmware commands after "LK". */
        val joey: Boolean = false,
    ) : GbxCart.Link {
        /** 1 MB, like a Photo! flash cart. */
        val rom = ByteArray(0x100000).also {
            "GAMEBOYCAMERA".toByteArray().copyInto(it, 0x134)
            it[0x147] = 0xFC.toByte()
        }
        val ram = ByteArray(CameraSave.SAVE_SIZE) { (it * 7 + it / 0x2000).toByte() }

        private val out = ArrayDeque<Byte>()
        private val inbox = ByteArrayOutputStream()
        private var address = 0L
        private var transferSize = 64
        private var accessMode = 0
        private var ramBank = 0
        private var cartPower = 0
        var chunkReads = 0

        private var baud = 0
        private var lkMode = !joey
        var gotKl = false
        private var romBank = 1
        override fun open(baud: Int) { this.baud = baud }
        override fun baud(baud: Int) { this.baud = baud }
        override fun close() {}

        /**
         * Like a USB bulk read from a CH340 (32-byte packets): it ends at [length] bytes or on a short packet.
         * If everything waiting is whole packets and [length] asks for more, the read times out and Android
         * drops what came in, as a real phone does.
         */
        override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (out.isEmpty()) { Thread.sleep(minOf(timeoutMs, 2).toLong()); return 0 }
            val want = minOf(length, buffer.size)
            if (out.size < want && out.size % 32 == 0) {
                repeat(out.size) { out.removeFirst() }
                Thread.sleep(minOf(timeoutMs, 2).toLong()); return 0
            }
            var n = 0
            while (n < want && out.isNotEmpty()) buffer[n++] = out.removeFirst()
            return n
        }

        override fun write(data: ByteArray, timeoutMs: Int) {
            if (baud != speed) return
            if (joey) {
                val t = String(data, Charsets.ISO_8859_1)
                when {
                    data.size == 2 && u(data, 0) == 0x55 && u(data, 1) == 0xAA -> { "Joey Jr V2++".forEach { reply(it.code) }; return }
                    t == "LK" -> { lkMode = true; return }
                    t == "KL" -> { lkMode = false; gotKl = true; return }
                }
                if (!lkMode) return
            }
            inbox.write(data)
            var buf = inbox.toByteArray()
            while (buf.isNotEmpty()) {
                val used = handle(buf)
                if (used == 0) break
                buf = buf.copyOfRange(used, buf.size)
            }
            inbox.reset(); inbox.write(buf)
        }

        private fun reply(vararg b: Int) = b.forEach { out.addLast(it.toByte()) }
        private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
        private fun int32(b: ByteArray, i: Int) =
            (u(b, i).toLong() shl 24) or (u(b, i + 1).toLong() shl 16) or (u(b, i + 2).toLong() shl 8) or u(b, i + 3).toLong()

        /** Handles one command at the start of [b]; returns the bytes it used, or 0 if it needs more. */
        private fun handle(b: ByteArray): Int = when (u(b, 0)) {
            0xFF, 0x18 -> 1 // Synchronize
            0x68 -> { reply(6); 1 }
            0x56 -> { reply(42); 1 }
            0xA1 -> {
                reply(8, 'L'.code, 0, 16, 6, 0x66, 0x00, 0x00, 0x00)
                val name = "GBxCart RW\u0000".toByteArray()
                reply(name.size); name.forEach { reply(it.toInt() and 0xFF) }
                reply(0x01) // cart power control
                if (sendsBootByte) reply(0x00)
                1
            }
            0xA3, 0xA5, 0xA8, 0xB4, 0xF3 -> { reply(1); 1 }
            0xF2 -> { cartPower = 1; reply(1); 1 }
            0xF4 -> { reply(cartPower); 1 }
            0xA6 -> if (b.size < 10) 0 else {
                val size = u(b, 1); val key = int32(b, 2); val value = int32(b, 6)
                when {
                    size == 4 && key == 0L -> address = value
                    size == 2 && key == 0L -> transferSize = value.toInt()
                    size == 1 && key == 1L -> accessMode = value.toInt()
                }
                reply(1); 10
            }
            0xB2 -> if (b.size < 6) 0 else {
                val at = int32(b, 1)
                if (at == 0x4000L) ramBank = u(b, 5)
                if (at in 0x2000L..0x2FFFL) romBank = u(b, 5)
                reply(1); 6
            }
            0xB1 -> {
                chunkReads++
                val chunk = ByteArray(transferSize) { i ->
                    val a = (address + i).toInt()
                    if (accessMode == 3) ram[ramBank * 0x2000 + (a - 0xA000)] else if (a < 0x4000) rom[a] else rom[romBank * 0x4000 + (a - 0x4000)]
                }
                address += transferSize
                val sent = if (lossyReads > 0 && accessMode == 3) { lossyReads--; chunk.copyOf(transferSize - 5) } else chunk
                sent.forEach { reply(it.toInt() and 0xFF) }
                1
            }
            else -> error("Fake reader got unknown command 0x%02X".format(u(b, 0)))
        }
    }

    @Test fun l16ReaderWithoutBootByteConnectsAndReadsTheSave() {
        val reader = FakeReader(sendsBootByte = false)
        GbxCart(reader).use { cart ->
            cart.open()
            assertEquals('L', cart.firmware!!.cfwId)
            assertEquals(16, cart.firmware!!.fwVersion)
            assertTrue(cart.firmware!!.cartPowerControl)
            val camera = CameraCart(cart)
            assertEquals("GAMEBOYCAMERA", camera.checkCamera())
            assertArrayEquals(reader.ram, camera.readSave({ _, _ -> }))
        }
    }

    @Test fun newerFirmwareWithBootByteStillWorks() {
        val reader = FakeReader(sendsBootByte = true)
        GbxCart(reader).use { cart ->
            cart.open()
            assertEquals("GAMEBOYCAMERA", CameraCart(cart).checkCamera())
        }
    }

    @Test fun shortChunkIsReadAgain() {
        val reader = FakeReader(lossyReads = 3)
        GbxCart(reader).use { cart ->
            cart.open()
            val camera = CameraCart(cart)
            camera.checkCamera()
            assertArrayEquals(reader.ram, camera.readSave({ _, _ -> }))
        }
        assertEquals(0, reader.lossyReads)
    }

    @Test fun albumPhotosAreReadFirstAndTheSaveIsStillWhole() {
        val reader = FakeReader()
        GbxCart(reader).use { cart ->
            cart.open()
            val camera = CameraCart(cart)
            camera.checkCamera()
            val seen = mutableListOf<Int>()
            var slot20AtFirstHalf = false
            var calls = 0
            val data = camera.readSave({ _, _ -> }, firstSlots = { listOf(20, 3) }) { _, isRead ->
                calls++
                if (isRead(CameraSave.slotOffset(20)) && seen.isEmpty()) { seen += 20; slot20AtFirstHalf = calls <= 2 * 16 + 16 }
                if (isRead(CameraSave.slotOffset(3)) && 3 !in seen) seen += 3
            }
            assertArrayEquals(reader.ram, data)
            assertEquals(listOf(20, 3), seen)
            assertTrue("slot 20 came right after bank 0", slot20AtFirstHalf)
        }
    }

    @Test fun gbxCartAnswersAtOneMegabaud() {
        val reader = FakeReader()
        GbxCart(reader).use { cart -> cart.open(); assertEquals("GAMEBOYCAMERA", CameraCart(cart).checkCamera()) }
    }

    @Test fun gbFlashIsTriedAgainAtTwoMegabaud() {
        val reader = FakeReader(speed = 2_000_000)
        GbxCart(reader).use { cart ->
            cart.open()
            assertEquals('L', cart.firmware!!.cfwId)
            assertArrayEquals(reader.ram, CameraCart(cart).readSave({ _, _ -> }))
        }
    }

    @Test fun joeyJrSaysHelloAndSwitchesBackOnClose() {
        val reader = FakeReader(speed = 2_000_000, joey = true)
        GbxCart(reader).use { cart ->
            cart.open(GbxCart.Kind.JOEY_JR)
            assertEquals("GAMEBOYCAMERA", CameraCart(cart).checkCamera())
        }
        assertTrue(reader.gotKl)
    }

    @Test fun photoRollsAreReadFromFlashRom() {
        val reader = FakeReader()
        // Roll 2 (index 1) holds a save with two photos; the others are erased flash.
        java.util.Arrays.fill(reader.rom, 0x20000, reader.rom.size, 0xFF.toByte())
        val save = CameraSave.erasedImage()
        val order = ByteArray(30) { if (it < 2) it.toByte() else 0xFF.toByte() }
        CameraSave.albumBlock(order).let { it.copyInto(save, 0x11B2); it.copyInto(save, 0x11D7) }
        for (k in 0 until 0x1000) save[CameraSave.slotOffset(0) + k] = (k * 3).toByte()
        save.copyInto(reader.rom, 0x40000)
        GbxCart(reader).use { cart ->
            cart.open()
            val rolls = CameraCart(cart).readRolls()
            assertEquals(listOf(2), rolls.map { it.first })
            assertArrayEquals(save, rolls[0].second)
            assertEquals(2, CameraSave(rolls[0].second).activeCount)
        }
    }
}
