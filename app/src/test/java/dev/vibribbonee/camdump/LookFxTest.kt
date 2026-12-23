package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookFxTest {
    /** Settings in memory. */
    private class Mem : android.content.SharedPreferences {
        val m = HashMap<String, Any?>()
        override fun getAll() = m
        override fun getString(k: String?, d: String?) = m[k] as String? ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String?, d: MutableSet<String>?) = m[k] as MutableSet<String>? ?: d
        override fun getInt(k: String?, d: Int) = m[k] as Int? ?: d
        override fun getLong(k: String?, d: Long) = m[k] as Long? ?: d
        override fun getFloat(k: String?, d: Float) = m[k] as Float? ?: d
        override fun getBoolean(k: String?, d: Boolean) = m[k] as Boolean? ?: d
        override fun contains(k: String?) = k in m
        override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit() = object : android.content.SharedPreferences.Editor {
            override fun putString(k: String, v: String?) = apply { m[k] = v }
            override fun putStringSet(k: String, v: MutableSet<String>?) = apply { m[k] = v }
            override fun putInt(k: String, v: Int) = apply { m[k] = v }
            override fun putLong(k: String, v: Long) = apply { m[k] = v }
            override fun putFloat(k: String, v: Float) = apply { m[k] = v }
            override fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
            override fun remove(k: String) = apply { m.remove(k) }
            override fun clear() = apply { m.clear() }
            override fun commit() = true
            override fun apply() {}
        }
    }

    @Test fun everyLooksOwnEffectsAreOfferedThere() = IntroStyle.entries.forEach { t ->
        val f = LookFx.of(t); val player = t == IntroStyle.GBP; val ctr = t == IntroStyle.CTR
        assertTrue("$t load", f.load in LoadEffect.choicesFor(player, ctr))
        assertTrue("$t send", f.send in SendLook.shownIn(player))
        assertTrue("$t combine", f.combine in CombineLook.shownIn(player, ctr))
        assertTrue("$t delete", f.delete in DeleteLook.shownIn(!player && !ctr))
        assertTrue("$t save", f.save in SaveStyle.shownIn(player))
        assertTrue("$t erase", f.erase in EraseLook.shown)
        assertTrue("$t plug", f.plug in PlugLook.shown)
        assertTrue("$t page", f.page in PageLook.shown)
    }

    @Test fun nothingPickedFollowsTheLook() {
        var look = IntroStyle.SGB
        val fx = FxPick(Mem(), "combineLook", CombineLook.entries, { it in CombineLook.shownIn(look == IntroStyle.GBP, look == IntroStyle.CTR) }) { LookFx.of(look).combine }
        assertNull(fx.pick); assertEquals(CombineLook.PILE, fx.now)
        look = IntroStyle.GBP; assertEquals(CombineLook.JOSTLE, fx.now)
    }

    @Test fun aPickThatDoesntFitWaitsForItsLook() {
        var look = IntroStyle.GBP; val mem = Mem()
        val fx = FxPick(mem, "combineLook", CombineLook.entries, { it in CombineLook.shownIn(look == IntroStyle.GBP, look == IntroStyle.CTR) }) { LookFx.of(look).combine }
        fx.set(CombineLook.JOSTLE)
        look = IntroStyle.CTR; assertNull(fx.pick); assertEquals(CombineLook.LAYERS, fx.now)
        look = IntroStyle.GBP; assertEquals(CombineLook.JOSTLE, fx.pick)
        fx.set(null); assertTrue("combineLook" !in mem.m && !fx.custom)
    }

    @Test fun anOlderPickIsKept() {
        val mem = Mem().apply { m["deleteLook"] = DeleteLook.OFF.ordinal }
        assertEquals(DeleteLook.OFF, FxPick(mem, "deleteLook", DeleteLook.entries) { DeleteLook.STAMP }.now)
    }
}
