package com.rm.acidulous.ui

/** The headings an effect type list is grouped under, in order. */
internal val FX_GROUPS = listOf("dynamics", "time", "filter", "pitch", "space", "other")

private val FX_GROUP_OF: Map<String, String> = buildMap {
    for (t in listOf("compressor", "gate", "deesser", "smash", "transient", "swell")) put(t, "dynamics")
    for (t in listOf("delay", "chorus", "flanger", "phaser", "tremolo", "rotary", "slicer")) put(t, "time")
    for (t in listOf("filter", "eq", "resonator", "mouth", "vessel")) put(t, "filter")
    for (t in listOf("shifter", "harmonizer", "grain")) put(t, "pitch")
    for (t in listOf("reverb", "venue", "width", "midside")) put(t, "space")
}

/** Which heading an effect type goes under; anything not named is "other". */
internal fun fxGroupOf(type: String): String = FX_GROUP_OF[type.lowercase()] ?: "other"

/** [types] under their headings in [FX_GROUPS] order, each keeping the engine's order; empty headings are left out. */
internal fun groupFxTypes(types: List<String>): List<Pair<String, List<String>>> {
    val by = types.groupBy { fxGroupOf(it) }
    return FX_GROUPS.mapNotNull { g -> by[g]?.let { g to it } }
}
