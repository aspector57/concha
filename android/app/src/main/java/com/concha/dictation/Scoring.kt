package com.concha.dictation

/**
 * How the test screens compare two sentences. Capitals and punctuation are ignored, and
 * number words equal digits ("three" = "3", "forty five" = "45"), "Doctor" = "Dr.", and
 * spoken "um"/"uh" are not counted as missing.
 */
object Scoring {

    private val units = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19
    )
    private val tens = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90
    )
    private val fillers = setOf("um", "uh", "er", "erm", "hmm")

    /** The sentence as a list of plain, comparable words. */
    fun words(s: String): List<String> {
        val raw = s.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(' ').filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var i = 0
        while (i < raw.size) {
            val w = raw[i]
            when {
                w in fillers -> {}
                w == "doctor" || w == "dr" -> out.add("dr")
                w == "mister" || w == "mr" -> out.add("mr")
                w == "okay" || w == "ok" -> out.add("ok")
                w in tens -> {
                    val ten = tens.getValue(w)
                    val one = raw.getOrNull(i + 1)?.let { units[it] }
                    if (one != null && one in 1..9) { out.add((ten + one).toString()); i++ } else out.add(ten.toString())
                }
                w in units -> out.add(units.getValue(w).toString())
                else -> out.add(w)
            }
            i++
        }
        return out
    }

    /** How much of [expected] was matched by [got], 0 to 100 (counting wrong, missing and extra words). */
    fun score(expected: String, got: String): Int {
        val a = words(expected); val b = words(got)
        if (a.isEmpty()) return 0
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (x in 0..a.size) d[x][0] = x
        for (y in 0..b.size) d[0][y] = y
        for (x in 1..a.size) for (y in 1..b.size)
            d[x][y] = minOf(d[x - 1][y] + 1, d[x][y - 1] + 1, d[x - 1][y - 1] + if (a[x - 1] == b[y - 1]) 0 else 1)
        return maxOf(0, 100 - d[a.size][b.size] * 100 / a.size)
    }
}
