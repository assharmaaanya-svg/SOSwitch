package com.soswitch.app.incident

// evidence is stored as one line per item with tab separated fields. the type and group are
// identifiers with no tabs or line breaks, which encode checks, so a line can always be split
// back the way it was written. anything that does not read back cleanly is reported, never guessed
object EvidenceCodec {
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun encode(items: List<EvidenceSummary>): String = items.joinToString("\n") {
        require(ID.matches(it.type) && ID.matches(it.group)) { "evidence names must be identifiers" }
        require(it.llr.isFinite() && it.ageAtCaptureSec.isFinite())
        "${it.type}\t${it.group}\t${it.llr}\t${it.ageAtCaptureSec}"
    }

    fun decode(s: String): List<EvidenceSummary> {
        if (s.isEmpty()) return emptyList()
        return s.split("\n").map { line ->
            val f = line.split("\t")
            require(f.size == 4) { "evidence line has ${f.size} fields" }
            require(ID.matches(f[0]) && ID.matches(f[1])) { "evidence names are not identifiers" }
            val llr = f[2].toDouble()
            val age = f[3].toDouble()
            require(llr.isFinite() && age.isFinite() && age >= 0) { "evidence numbers out of range" }
            EvidenceSummary(f[0], f[1], llr, age)
        }
    }
}
