package crazydude.com.telemetry.operation

import crazydude.com.telemetry.manager.FlightPlanManager
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.vectoring.VectoringConfig

/**
 * The world the flights happen in: lives as long as the service, not stored in logs. Plain data:
 * only the [FlightOperation] changes it, under its lock.
 */
class Environment {
    /** Where the pilot (the phone) is; null: not known. */
    var pilot: Position? = null
    /** Aircraft around the pilot, from the latest FlightRadar24 fetch. */
    var traffic: List<Aircraft> = emptyList()
    /** The flight plans, as loaded from the configuration. */
    var flightPlans: List<FlightPlanManager.FlightPlan> = emptyList()
    /** The drone zones (utm.ans.lt), newest copy we have; empty: switched off or none yet. */
    var zones: List<Zone> = emptyList()
    /** When [zones] were downloaded; null: no zones. */
    var zonesFetchedAtMs: Long? = null
    /** The aerodrome traffic zones with their safety distance; empty: switched off. */
    var atz: List<Zone> = emptyList()
    /** Vectoring as set in the settings. */
    var vectoring = VectoringConfig()

    fun snapshot() = EnvironmentSnapshot(pilot, traffic, flightPlans, zones, zonesFetchedAtMs, atz, vectoring)
}

class EnvironmentSnapshot(
    val pilot: Position?,
    val traffic: List<Aircraft>,
    val flightPlans: List<FlightPlanManager.FlightPlan>,
    val zones: List<Zone>,
    val zonesFetchedAtMs: Long?,
    val atz: List<Zone>,
    val vectoring: VectoringConfig
)
