package crazydude.com.telemetry.operation

/**
 * Makes one list of the aircraft of several sources, each aircraft once. Two aircraft from
 * different sources are the same when the callsign or registration of one is the callsign or
 * registration of the other (light aircraft often send their registration as callsign),
 * whatever the case and punctuation. Positions are not compared. An aircraft without a callsign
 * and registration matches nothing: shown twice rather than hidden.
 */
object TrafficMerger {

    /** A position worse than this does not replace a slightly older one from FlightRadar24. */
    const val POOR_ACCURACY_M = 500f
    /** How much older FlightRadar24's position must be for a poor one to replace it. */
    const val POOR_ACCURACY_ADVANTAGE_S = 30L

    fun merge(fr24: List<Aircraft>, https: List<Aircraft>): List<Aircraft> {
        if (fr24.isEmpty()) return https
        if (https.isEmpty()) return fr24
        val byKey = HashMap<String, MutableList<Int>>()
        https.forEachIndexed { i, a -> keys(a).forEach { byKey.getOrPut(it) { ArrayList(1) }.add(i) } }
        val taken = BooleanArray(https.size)
        val merged = fr24.mapTo(ArrayList(fr24.size + https.size)) { a ->
            val match = keys(a).asSequence().flatMap { byKey[it].orEmpty().asSequence() }.firstOrNull { !taken[it] }
            if (match == null) a else {
                taken[match] = true
                mergeOne(a, https[match])
            }
        }
        https.filterIndexedTo(merged) { i, _ -> !taken[i] }
        return merged
    }

    /** The same aircraft, seen by the same source or by different ones. */
    fun same(a: Aircraft, b: Aircraft): Boolean = a.id == b.id || keys(a).any { it in keys(b) }

    /** Position, altitude and motion of the better fix; the rest from whichever knows it. */
    private fun mergeOne(fr24: Aircraft, https: Aircraft): Aircraft {
        val fix = if (httpsFixIsBetter(fr24, https)) https else fr24
        val other = if (fix === fr24) https else fr24
        return fix.copy(
            id = fr24.id,
            altMeters = fix.altMeters ?: other.altMeters,
            speedKmh = fix.speedKmh ?: other.speedKmh,
            track = fix.track ?: other.track,
            callsign = fr24.callsign.ifEmpty { https.callsign },
            flightNumber = fr24.flightNumber.ifEmpty { https.flightNumber },
            registration = fr24.registration.ifEmpty { https.registration },
            aircraftType = fr24.aircraftType.ifEmpty { https.aircraftType },
            route = fr24.route.ifEmpty { https.route },
            sources = fr24.sources + https.sources
        )
    }

    private fun httpsFixIsBetter(fr24: Aircraft, https: Aircraft): Boolean {
        val poor = (https.accuracyM ?: 0f) > POOR_ACCURACY_M
        val httpsTime = https.fixTimeS ?: return false
        val fr24Time = fr24.fixTimeS ?: return !poor
        return httpsTime - fr24Time > (if (poor) POOR_ACCURACY_ADVANTAGE_S else 0)
    }

    private fun keys(a: Aircraft): Set<String> =
        setOf(normalize(a.callsign), normalize(a.registration)).filterTo(LinkedHashSet(2)) { it.isNotEmpty() }

    /** "ly-abc" and "LYABC " are the same. */
    fun normalize(name: String): String =
        buildString(name.length) { for (c in name) if (c.isLetterOrDigit()) append(c.toUpperCase()) }
}
