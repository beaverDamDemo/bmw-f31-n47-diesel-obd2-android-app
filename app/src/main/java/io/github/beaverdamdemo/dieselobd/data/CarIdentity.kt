package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.obd.EngineType

/**
 * A car the app has seen: identified by its VIN, or (no VIN, as in many cars before ~2008) by
 * which values its engine computer offers, see [CarIdentity.signature].
 * Everything about it is worked out automatically; a name, weight and red line can be set.
 */
data class Car(
    val id: Long,
    val vin: String?,
    val engine: EngineType,
    /** Turbocharged? null = not known yet (see [CarIdentity.turboFromPids] and [CarIdentity.turboFromBoost]). */
    val turbo: Boolean?,
    /** Car + driver weight in kg for climb comparison and efficiency map; null = not set yet. */
    val massKg: Int?,
    /** Name given by the user; null = [label] is worked out. */
    val name: String? = null,
    /** Revs where the red zone starts, set by the user; null = typical for the engine type. */
    val redline: Int? = null,
    /** See [CarIdentity.signature]; null for cars only known from old rides. */
    val signature: String? = null,
) {
    val massOrDefault: Int get() = massKg ?: HillComparison.DEFAULT_MASS_KG.toInt()
    val isDemo: Boolean get() = vin?.contains("DEMO") == true || signature?.startsWith(CarIdentity.DEMO_SIGNATURE) == true
    /** e.g. "BMW · diesel · turbo" – what the user sees. */
    val label: String get() = name ?: autoLabel
    val autoLabel: String get() = CarIdentity.label(vin, engine, turbo, demo = isDemo)
}

/**
 * Works out what a car is from what it reports – nothing is hard-coded per model:
 * - the VIN gives the maker (first 3 characters, the world manufacturer code);
 * - PID 0x01 gives diesel or petrol (read on connect, see [io.github.beaverdamdemo.dieselobd.obd.ObdParser.parseEngineType]);
 * - turbo PIDs or boost above outside air pressure give "turbo"; no boost at full load "no turbo";
 * - for rides recorded before cars were saved, the values in the ride tell diesel from petrol.
 *
 * Pure logic, no Android: covered by unit tests.
 */
object CarIdentity {
    /** World manufacturer codes (VIN characters 1–3) of common European makes. */
    private val MAKERS = mapOf(
        "WBA" to "BMW", "WBS" to "BMW M", "WBY" to "BMW i", "WMW" to "MINI",
        "WVW" to "Volkswagen", "WVG" to "Volkswagen", "WV1" to "Volkswagen", "WV2" to "Volkswagen",
        "WAU" to "Audi", "WUA" to "Audi", "TMB" to "Škoda", "VSS" to "SEAT", "VSE" to "SEAT",
        "WDB" to "Mercedes-Benz", "WDD" to "Mercedes-Benz", "WDC" to "Mercedes-Benz", "W1K" to "Mercedes-Benz",
        "WF0" to "Ford", "WFO" to "Ford", "W0L" to "Opel", "W0V" to "Opel",
        "VF1" to "Renault", "VF3" to "Peugeot", "VF7" to "Citroën", "VR3" to "Peugeot", "VR7" to "Citroën",
        "ZFA" to "Fiat", "ZAR" to "Alfa Romeo", "UU1" to "Dacia", "VNK" to "Toyota", "SB1" to "Toyota",
        "JTD" to "Toyota", "JMZ" to "Mazda", "TMA" to "Hyundai", "KMH" to "Hyundai", "U5Y" to "Kia",
        "KNA" to "Kia", "YV1" to "Volvo", "SAL" to "Land Rover", "SAJ" to "Jaguar", "JN1" to "Nissan",
        "SJN" to "Nissan", "VSK" to "Nissan", "JHM" to "Honda", "SHH" to "Honda", "JSA" to "Suzuki",
        "TSM" to "Suzuki", "VWV" to "Volkswagen",
    )

    fun maker(vin: String): String? = MAKERS[vin.take(3).uppercase()]

    /**
     * What the user sees, e.g. "BMW · diesel · turbo" or "Demo: Volkswagen · petrol · turbo".
     * Parts that aren't known yet are left out.
     */
    fun label(vin: String?, engine: EngineType, turbo: Boolean?, demo: Boolean = vin?.contains("DEMO") == true): String {
        val parts = buildList {
            add(vin?.let { maker(it) } ?: "Car")
            if (engine != EngineType.UNKNOWN) add(engine.label.lowercase())
            when (turbo) {
                true -> add("turbo")
                false -> add("no turbo")
                null -> {}
            }
        }
        return (if (demo) "Demo: " else "") + parts.joinToString(" · ")
    }

    const val DEMO_SIGNATURE = "DEMO"

    /**
     * Tells cars without a VIN apart: kind of connection plus which of the first 32 standard values
     * the engine computer offers. Two different models practically never offer the same set; two
     * cars of the same model can. Only the first block is used: it is read on every connect,
     * while a later one could be missed once and make the same car look like a new one.
     */
    fun signature(isCan: Boolean, supportedPids: Set<Int>, demo: Boolean = false): String? {
        val first = supportedPids.filter { it in 1..0x20 }
        if (first.isEmpty()) return null
        val bits = first.fold(0L) { acc, pid -> acc or (1L shl (0x20 - pid)) }
        return (if (demo) "$DEMO_SIGNATURE-" else "") + (if (isCan) "CAN-" else "K-") + "%08X".format(bits)
    }

    /**
     * The known car that is connected now, or null for a new one.
     * - With a VIN: the car with that VIN, else one seen before without it (missed that time, or
     *   known only from old rides), which then gets the VIN.
     * - Without: the car with the same [signature] (one with a VIN counts too: the car may have
     *   failed to answer this once), else one known only from old rides of the same engine type.
     */
    fun match(cars: List<Car>, vin: String?, engine: EngineType, signature: String?, demo: Boolean): Car? {
        val own = cars.filter { it.isDemo == demo }
        val sameSignature = own.filter { signature != null && it.signature == signature }
        val fromOldRides = own.firstOrNull { !demo && it.vin == null && it.signature == null && it.engine == engine }
        if (vin != null) return cars.firstOrNull { it.vin == vin } ?: sameSignature.firstOrNull { it.vin == null } ?: fromOldRides
        return sameSignature.firstOrNull { it.vin == null } ?: sameSignature.singleOrNull() ?: fromOldRides
    }

    /** Standard PIDs only a turbocharged engine has: turbo inlet pressure, boost control, vanes, turbo speed and temperatures. */
    val TURBO_PIDS = setOf(0x6F, 0x70, 0x71, 0x74, 0x75, 0x76)

    /** true when the car supports any turbo PID; null otherwise (many turbo cars don't report them). */
    fun turboFromPids(supportedPids: Set<Int>): Boolean? = if (supportedPids.any { it in TURBO_PIDS }) true else null

    /** Boost (bar above outside air) that only a turbo reaches. */
    const val TURBO_BOOST_BAR = 0.3
    /** Without a turbo the intake stays at or below outside air pressure, even with the pedal floored. */
    const val NO_TURBO_MAX_BOOST_BAR = 0.15
    /** Samples at high load (2 per second) needed before saying "no turbo". */
    const val NO_TURBO_MIN_HARD_SAMPLES = 20

    /**
     * Turbo from a ride's boost values.
     * @param maxBoostBar highest boost in the ride, null when the car gave no boost
     * @param hardSamples samples with engine load of 85 % or more and a boost value
     * @return true at clear boost, false when hard driving never built any, null when the ride can't tell
     */
    fun turboFromBoost(maxBoostBar: Double?, hardSamples: Int): Boolean? = when {
        maxBoostBar == null -> null
        maxBoostBar >= TURBO_BOOST_BAR -> true
        maxBoostBar < NO_TURBO_MAX_BOOST_BAR && hardSamples >= NO_TURBO_MIN_HARD_SAMPLES -> false
        else -> null
    }

    /** Combines what was known with a new finding: "turbo" always wins (one clear boost is proof). */
    fun mergeTurbo(known: Boolean?, found: Boolean?): Boolean? = when {
        known == true || found == true -> true
        found == false -> false
        else -> known
    }

    /**
     * Which car a screen shows: the one the user picked, else the connected car, else the car of
     * the latest ride, else the first. Only cars in [cars] (those with data for the screen) count.
     */
    fun choose(cars: List<Car>, picked: Long?, connected: Long?, latest: Long?): Car? =
        cars.firstOrNull { it.id == picked } ?: cars.firstOrNull { it.id == connected }
            ?: cars.firstOrNull { it.id == latest } ?: cars.firstOrNull()

    /** Values only a diesel reports (rail pressure is left out: petrol direct injection has it too). */
    val DIESEL_KEYS = listOf("inj_qty", "inj_timing", "egr_cmd", "egr_err", "dpf_temp", "dpf_dp", "vgt_cmd", "vgt_act")
    /** Values only a petrol engine reports. */
    val PETROL_KEYS = listOf("lambda", "lambda_v", "stft", "ltft", "timing_adv", "fuel_sys", "fuel_calc", "o2_s2")

    /**
     * Diesel or petrol from how many samples of a ride had diesel-only and petrol-only values
     * (counts per key, as returned by the database). UNKNOWN when neither shows up.
     */
    fun engineFromRecordedValues(counts: Map<String, Int>): EngineType {
        val diesel = DIESEL_KEYS.sumOf { counts[it] ?: 0 }
        val petrol = PETROL_KEYS.sumOf { counts[it] ?: 0 }
        return when {
            diesel == 0 && petrol == 0 -> EngineType.UNKNOWN
            diesel > petrol -> EngineType.DIESEL
            else -> EngineType.PETROL
        }
    }

    /** VIN of the demo cars, by the adapter name older demo rides were saved with. */
    fun demoVin(device: String): String? = when {
        !device.startsWith("Demo car") -> null
        device.contains("Polo") -> "WVWZZZ6RZCDEMO001"
        else -> "WBA8K1100DEMO0000"
    }
}
