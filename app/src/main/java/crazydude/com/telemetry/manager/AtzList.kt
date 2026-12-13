package crazydude.com.telemetry.manager

import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Zone
import crazydude.com.telemetry.utils.GeoUtils

/**
 * The aerodrome traffic zones (ATZ) of Lithuania, from AIP Lithuania ENR 2.2 §4, valid from
 * 29 OCT 2026: class G, from the ground, radio mandatory, 3 NM around the centre (some are cut
 * along a line, see the AIP). Shown, and warned of, as a circle of a chosen radius around the
 * centre (the arc centre for the ATZs that are not whole circles): a safety distance, larger
 * than the ATZ itself.
 */
object AtzList {

    class Aerodrome(
        val ident: String,
        val name: String,
        val aerodrome: String,
        val lat: Double,
        val lon: Double,
        /** As published, e.g. "2500 FT MSL". */
        val upper: String,
        val radio: String,
        val frequencyMhz: String,
        val phone: String
    )

    val AERODROMES = listOf(
        Aerodrome("EYKS", "Aleksotas", "KAUNAS / S. DARIAUS IR S. GIRENO AD", 54.879722, 23.880833, "1200 FT MSL", "Aleksotas Radio", "135.505", "+370 37 29 19 12"),
        Aerodrome("EYAL", "Alytus", "ALYTUS AD", 54.412778, 24.055556, "2500 FT MSL", "Nemunas Radio", "122.455", "+370 687 32 889"),
        Aerodrome("EYSB", "Barysiai", "BARYSIAI AD", 56.070556, 23.558056, "1500 FT MSL", "Barysiai Radio", "122.055", "+370 601 49 555, +370 631 88 853"),
        Aerodrome("EYBI", "Birzai", "BIRZAI AD", 56.174722, 24.761944, "2500 FT MSL", "Birzai Radio", "122.305", "+370 698 78 459"),
        Aerodrome("EYDR", "Druskininkai", "DRUSKININKAI AD", 54.015278, 23.943056, "2500 FT MSL", "Druskininkai Radio", "119.655", "+370 618 00 445, +370 615 15 060"),
        Aerodrome("EYIG", "Ignalina", "IGNALINA AD", 55.244167, 26.172222, "2500 FT MSL", "Ignalina Radio", "119.605", "+370 626 66 602"),
        Aerodrome("EYPI", "Istra", "PANEVEZYS / ISTRA AD", 55.8275, 24.358333, "2500 FT MSL", "Istra Radio", "123.205", "+370 616 86 996, +370 682 62 139"),
        Aerodrome("EYKT", "Kartena", "KARTENA AD", 55.920278, 21.567222, "2000 FT MSL", "Kartena Radio", "123.255", "+370 698 78 694, +370 652 92 222"),
        Aerodrome("EYKL", "Klaipeda", "KLAIPEDA AD", 55.711944, 21.242778, "800 FT MSL", "Klaipeda Radio", "119.605", "+370 601 15 021, +370 46 41 15 67"),
        Aerodrome("EYKP", "Kupiskis", "KUPISKIS AD", 55.924722, 24.9525, "2500 FT MSL", "Kupiskis Radio", "119.655", "+370 681 15 836"),
        Aerodrome("EYVK", "Kyviskes", "KYVISKES AD", 54.668333, 25.515833, "2000 FT MSL", "Kyviskes Radio", "122.855", "+370 5 274 4809, +370 613 07 235, +370 614 12 023"),
        Aerodrome("EYMA", "Mazeikiai", "MAZEIKIAI J. KUMPIKEVICIUS AD", 56.230833, 22.259722, "2500 FT MSL", "Tirksliai Radio", "120.355", "+370 614 74 329, +370 686 70 374"),
        Aerodrome("EYMO", "Moletai", "MOLETAI AD", 55.113056, 25.336667, "2500 FT MSL", "Moletai Radio", "122.055", "+370 612 40 921, +370 698 72 294"),
        Aerodrome("EYNI", "Nida", "NIDA AD", 55.328056, 21.048056, "2500 FT MSL", "Nida Radio", "128.705", "+370 685 03710"),
        Aerodrome("EYVP", "Paluknys", "PALUKNYS AD", 54.483056, 24.992222, "2000 FT MSL", "Paluknys Radio", "119.105", "+370 633 02 222, +370 615 15 060"),
        Aerodrome("EYPN", "Panevezys", "PANEVEZYS AD", 55.708889, 24.345278, "2500 FT MSL", "Panevezys Radio", "128.205", "+370 671 89 891"),
        Aerodrome("EYPR", "Pociunai", "POCIUNAI AD", 54.653611, 24.056389, "2500 FT MSL", "Pociunai Radio", "119.005", "+370 698 10 510"),
        Aerodrome("EYRO", "Rojunai", "ROJUNAI AD", 55.611111, 24.2175, "2500 FT MSL", "Rojunai Radio", "130.355", "+370 699 26 489, +370 620 21777"),
        Aerodrome("EYRD", "Rudiskes", "RUDISKES AD", 54.495556, 24.7175, "2500 FT MSL", "Rudiskes Radio", "122.355", "+370 612 96 006"),
        Aerodrome("EYMM", "Sasnava", "SASNAVA AD", 54.662222, 23.452222, "2500 FT MSL", "Sasnava Radio", "120.355", "+370 687 32 143"),
        Aerodrome("EYSE", "Seduva", "SEDUVA AD", 55.746389, 23.804722, "1500 FT MSL", "Seduva Radio", "120.030", "+370 659 75 252, +370 682 55 408"),
        Aerodrome("EYTR", "Taurage", "TAURAGE AD", 55.231667, 22.150278, "2500 FT MSL", "Taurage Radio", "122.230", "+370 601 94 232"),
        Aerodrome("EYTL", "Telsiai", "TELSIAI AD", 55.986389, 22.287778, "2500 FT MSL", "Telsiai Radio", "122.355", "+370 605 22 280"),
        Aerodrome("EYUT", "Utena", "UTENA AD", 55.489167, 25.718333, "2500 FT MSL", "Utena Radio", "122.230", "+370 698 38 949"),
        Aerodrome("EYZA", "Zarasai", "ZARASAI AD", 55.751667, 26.261944, "2500 FT MSL", "Zarasai Radio", "123.255", "+370 385 37 155, +370 685 36 006")
    )

    private const val FEET = 0.3048
    private const val CIRCLE_POINTS = 72

    /** The ATZs as zones: circles of [radiusKm] around their centres. */
    fun zones(radiusKm: Int): List<Zone> = AERODROMES.map { a ->
        val centre = Position(a.lat, a.lon)
        val circle = (0 until CIRCLE_POINTS).map { i ->
            val p = GeoUtils.computeOffset(a.lat, a.lon, radiusKm * 1000.0, i * 360.0 / CIRCLE_POINTS)
            Position(p.first, p.second)
        }
        Zone(
            id = a.ident,
            name = a.name,
            restriction = Zone.Restriction.ATZ,
            reason = "Aerodrome traffic zone",
            polygons = listOf(listOf(circle)),
            lower = "GND",
            upper = a.upper,
            lowerMeters = 0,
            upperMeters = a.upper.split(" ").firstOrNull()?.toIntOrNull()?.let { (it * FEET).toInt() },
            validFromMs = null,
            validToMs = null,
            fillColor = null,
            strokeColor = null,
            message = "${a.aerodrome}. ${a.radio} ${a.frequencyMhz} MHz, tel. ${a.phone}.",
            centre = centre,
            radiusKm = radiusKm
        )
    }
}
