package com.cleo.cleos.focus

/**
 * During a cancelled home gesture the launcher can resume and stop without
 * the underlying activity ever pausing. Keep that target only for HOME.
 */
internal class CoachForeground(private val target: String, private val homes: Set<String>) {
    private var resumed = false
    private var activity: String? = null
    private var coveringHome: String? = null
    val visible get() = resumed && coveringHome == null
    val inGesture get() = resumed && coveringHome != null

    fun resume(pkg: String?, name: String? = null) {
        when {
            pkg == target -> {
                resumed = true
                activity = name
                coveringHome = null
            }
            resumed && pkg in homes -> coveringHome = pkg
            else -> reset()
        }
    }

    fun leave(pkg: String?, name: String? = null) {
        when (pkg) {
            target -> if (name == null || activity == null || activity == name) reset()
            coveringHome -> coveringHome = null
        }
    }

    fun reset() {
        resumed = false
        activity = null
        coveringHome = null
    }
}

/** Some devices publish usage events after the poll covering their timestamp.
 * Replay a short overlapping interval, never crossing a lock or session boundary.
 * Only the final foreground state of each poll drives the reminder.
 */
internal class CoachWindow(start: Long) {
    private var boundary = start
    private var previous = start
    var stale = false
        private set

    fun begin(end: Long, unlocked: Boolean): Long? {
        stale = end - previous > 10_000
        if (!unlocked || end < previous) {
            boundary = end
            previous = end
            return null
        }
        previous = end
        return maxOf(boundary, end - 10_000)
    }
}
