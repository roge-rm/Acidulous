package com.rm.acidulous.model

/** Which table a unit's parameters come from. */
enum class UnitKind { Machine, Effect, Modifier }

/**
 * A parameter [was] names and the song now doesn't, on a unit of the same
 * [type] in both. [track] is the track's index, or -1 for the song's own units
 * (sends, master and group inserts, input).
 */
data class DroppedParam(val track: Int, val unit: String, val kind: UnitKind, val type: String, val name: String)

/**
 * Every parameter [was] names that [now] doesn't, where the unit kept its type.
 *
 * A push only sends what the song names and the engine keeps a value until
 * another comes, so these are sent back to their defaults. An undo to before
 * a knob's first turn is one: the knob isn't named there.
 *
 * Tracks are matched by index, as the engine's racks are. [tracks] limits how
 * many are looked at.
 */
fun droppedParams(was: Song, now: Song, tracks: Int = Int.MAX_VALUE): List<DroppedParam> {
    if (was === now) return emptyList()
    val out = ArrayList<DroppedParam>()
    fun compare(track: Int, unit: String, kind: UnitKind, typeWas: String, typeNow: String, before: Map<String, Float>, after: Map<String, Float>) {
        if (before === after || typeWas != typeNow || typeNow.isEmpty()) return
        for (name in before.keys) if (name !in after) out += DroppedParam(track, unit, kind, typeNow, name)
    }
    fun slots(track: Int, kind: UnitKind, unit: (Int) -> String, a: List<UnitSlot>, b: List<UnitSlot>) {
        if (a === b) return
        for (i in 0 until minOf(a.size, b.size)) {
            val x = a[i]
            val y = b[i]
            if (x !== y) compare(track, unit(i), kind, x.type, y.type, x.params, y.params)
        }
    }
    val n = minOf(was.tracks.size, now.tracks.size, tracks)
    for (i in 0 until n) {
        val a = was.tracks[i]
        val b = now.tracks[i]
        if (a === b) continue
        if (a.machine !== b.machine) {
            compare(i, "machine", UnitKind.Machine, a.machine.type, b.machine.type, a.machine.params, b.machine.params)
        }
        slots(i, UnitKind.Effect, ::effectUnit, List(EFFECT_SLOTS) { a.effectAt(it) }, List(EFFECT_SLOTS) { b.effectAt(it) })
        slots(i, UnitKind.Modifier, ::modifierUnit, List(MODIFIER_SLOTS) { a.modifierAt(it) }, List(MODIFIER_SLOTS) { b.modifierAt(it) })
    }
    val m = was.master
    val k = now.master
    if (m !== k) {
        slots(-1, UnitKind.Effect, ::sendUnit, m.sends, k.sends)
        slots(-1, UnitKind.Effect, ::masterInsertUnit, m.inserts, k.inserts)
        for (g in 0 until minOf(m.groups.size, k.groups.size)) {
            slots(-1, UnitKind.Effect, { groupInsertUnit(g, it) }, m.groups[g].inserts, k.groups[g].inserts)
        }
    }
    slots(-1, UnitKind.Effect, ::inputUnit, List(INPUT_SLOTS) { was.inputAt(it) }, List(INPUT_SLOTS) { now.inputAt(it) })
    return out
}
