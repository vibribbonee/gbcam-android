package dev.vibribbonee.camdump

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Each look's own effects: what plays when the look's name is picked in Settings → Effects (the default). They follow
 * the look when it changes. Every one must be offered in its look (LookFxTest).
 */
internal class LookFx(
    val load: LoadEffect, val plug: PlugLook, val send: SendLook, val bundle: BundleLook, val combine: CombineLook,
    val save: SaveStyle, val delete: DeleteLook, val erase: EraseLook, val revive: ReviveLook, val page: PageLook, val hit: LibraryHit,
) {
    companion object {
        /** Original: hardly moves. Tiles are put down one by one, things stamp, stack and step; nothing turns or grows. */
        private val DMG = LookFx(LoadEffect.PIXELS, PlugLook.BLINK, SendLook.SHORT, BundleLook.HOP, CombineLook.STACK,
            SaveStyle.FOLDER, DeleteLook.STAMP, EraseLook.WIPE, ReviveLook.DEVELOP, PageLook.SLIDE, LibraryHit.POOF)
        /** Color: the same tiles with more life: lines of colour and sparkle. Still no turning or scaling: it couldn't. */
        private val GBC = LookFx(LoadEffect.DISSOLVE, PlugLook.SPARKLES, SendLook.FULL, BundleLook.HOP, CombineLook.COLLIDE,
            SaveStyle.BOOK, DeleteLook.SHRED, EraseLook.WIPE, ReviveLook.GLOW, PageLook.CURTAIN, LibraryHit.BOUNCE)
        /** Advance: sprites that turn and scale. */
        private val GBA = LookFx(LoadEffect.SHUFFLE, PlugLook.RING, SendLook.FULL, BundleLook.GULP, CombineLook.SPIN,
            SaveStyle.BOOK, DeleteLook.EXPLODE, EraseLook.SHRED, ReviveLook.GLOW, PageLook.FADE, LibraryHit.BOUNCE)
        /** Super: always moving. A TV, the mosaic, a vacuum and a scoop for the photos; they bounce onto a pile and go in a puff of smoke. */
        private val SGB = LookFx(LoadEffect.MOSAIC, PlugLook.RING, SendLook.VACUUM, BundleLook.SCOOP, CombineLook.PILE,
            SaveStyle.FOLDER, DeleteLook.POOF, EraseLook.EXPLODE, ReviveLook.GLOW, PageLook.MOSAIC, LibraryHit.WIGGLE)
        /** Player: shows off its cubes: they fly in and build the photo, jostle, and it breaks back into them. */
        private val GBP = LookFx(LoadEffect.FLY, PlugLook.RING, SendLook.BITS, BundleLook.SCOOP, CombineLook.JOSTLE,
            SaveStyle.FOLDER, DeleteLook.SHRED, EraseLook.EXPLODE, ReviveLook.DEVELOP, PageLook.SLIDE, LibraryHit.WIGGLE)
        /** 3DS: playful but smooth: presents, prints lining up in depth, and tipping over. */
        private val CTR = LookFx(LoadEffect.PRESENT, PlugLook.RING, SendLook.FULL, BundleLook.HOP, CombineLook.LAYERS,
            SaveStyle.BOOK, DeleteLook.FALL, EraseLook.WIPE, ReviveLook.DEVELOP, PageLook.SLIDE, LibraryHit.BOUNCE)

        fun of(t: IntroStyle) = when (t) {
            IntroStyle.OFF, IntroStyle.DMG -> DMG; IntroStyle.GBC -> GBC; IntroStyle.GBA -> GBA
            IntroStyle.SGB -> SGB; IntroStyle.GBP -> GBP; IntroStyle.CTR -> CTR
        }
    }
}

/**
 * One effect's setting, stored under [key] by ordinal; nothing stored = the look's own ([own]). A pick that doesn't fit
 * the look you're in ([fits]) stays stored and gives way to the look's own until you're back in one it fits.
 */
internal class FxPick<T : Enum<T>>(private val prefs: SharedPreferences, private val key: String, private val all: List<T>,
                                   private val fits: (T) -> Boolean = { true }, private val own: () -> T) {
    private var stored by mutableStateOf(all.getOrNull(prefs.getInt(key, -1)))
    /** What you picked, if it plays here; null: the look's own. */
    val pick: T? get() = stored?.takeIf(fits)
    val now: T get() = pick ?: own()
    val custom: Boolean get() = stored != null
    /** null: back to the look's own. */
    fun set(v: T?) { stored = v; prefs.edit().apply { if (v == null) remove(key) else putInt(key, v.ordinal) }.apply() }
}
