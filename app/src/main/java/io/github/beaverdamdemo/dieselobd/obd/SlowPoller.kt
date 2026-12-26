package io.github.beaverdamdemo.dieselobd.obd

/**
 * Chooses what to ask next on a slow connection (K-line, cars before ~2008), where one answer
 * takes about 0.1 s instead of 0.03 s and asking everything each cycle would leave the revs
 * seconds behind.
 *
 * Every cycle reads RPM and speed plus [EXTRAS_PER_CYCLE] other values: those that have waited
 * longest measured by their [PollRate]. So load comes round more often than coolant, and nothing
 * is starved however many values the car offers.
 *
 * Pure logic, no Android: covered by unit tests.
 */
class SlowPoller {
    companion object {
        const val EXTRAS_PER_CYCLE = 2
        /** Values that keep failing are only tried this seldom. */
        const val FAILING_EVERY = 50
        val ALWAYS = listOf(Pids.RPM, Pids.SPEED)
    }

    private val lastAsked = HashMap<String, Long>()

    fun next(cycle: Long, working: List<Pid>, failing: (Pid) -> Boolean = { false }): List<Pid> {
        val (broken, fine) = working.partition(failing)
        val always = fine.filter { it in ALWAYS }
        val candidates = fine.filter { it !in ALWAYS }.map { it to it.rate.every } + broken.map { it to FAILING_EVERY }
        val extras = candidates
            .map { (pid, every) -> pid to (cycle - (lastAsked[pid.key] ?: -FAILING_EVERY.toLong())).toDouble() / every }
            // Not before its turn: a car with few values would otherwise get coolant every cycle.
            .filter { (_, due) -> due >= 1.0 }
            .sortedByDescending { it.second }
            .take(EXTRAS_PER_CYCLE)
            .map { it.first }
        for (pid in extras) lastAsked[pid.key] = cycle
        return always + extras
    }
}
