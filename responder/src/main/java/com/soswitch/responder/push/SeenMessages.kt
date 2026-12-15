package com.soswitch.responder.push

// fcm can deliver the same alert twice when the backend cannot tell whether its first send
// went through, and the backend then resends with the same message id. this remembers recent
// ids so a copy is dropped instead of alerting the responder a second time. it is bounded so
// it never grows, and the oldest id is forgotten first, which is safe because the backend
// only resends within minutes while this holds the last few hundred alerts
class SeenMessages(private val capacity: Int = DEFAULT_CAPACITY, initial: List<String> = emptyList()) {
    private val order = ArrayDeque<String>()
    private val set = HashSet<String>()

    init {
        require(capacity > 0) { "capacity must be positive" }
        for (id in initial.takeLast(capacity)) if (set.add(id)) order.addLast(id)
    }

    // returns true the first time an id is seen and false for every copy after that
    fun firstTime(id: String): Boolean {
        if (!set.add(id)) return false
        order.addLast(id)
        while (order.size > capacity) set.remove(order.removeFirst())
        return true
    }

    fun snapshot(): List<String> = order.toList()

    companion object {
        const val DEFAULT_CAPACITY = 256
    }
}
