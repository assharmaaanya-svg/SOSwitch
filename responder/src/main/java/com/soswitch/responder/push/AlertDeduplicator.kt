package com.soswitch.responder.push

// decides whether a copy of an alert should be shown. an id is only remembered as seen once its
// notification was actually posted. if it were remembered first, a crash or a failed post in
// between would make every later copy of that alert silently disappear, which is the one
// failure a duplicate filter must never cause. showing a copy twice is the safe side to err on
//
// begin and finish must be called around the post. an id being posted is held in memory so a
// second copy arriving on another thread at the same moment is not shown twice
class AlertDeduplicator(private val load: () -> List<String>, private val save: (List<String>) -> Unit) {
    private val inFlight = HashSet<String>()

    @Synchronized
    fun begin(mid: String): Boolean {
        if (mid in inFlight) return false
        if (mid in load()) return false
        inFlight += mid
        return true
    }

    @Synchronized
    fun finish(mid: String, posted: Boolean) {
        inFlight -= mid
        if (!posted) return
        val seen = SeenMessages(initial = load())
        if (seen.firstTime(mid)) save(seen.snapshot())
    }
}
