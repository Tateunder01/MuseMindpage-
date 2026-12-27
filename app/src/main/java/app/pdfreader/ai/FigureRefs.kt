package app.pdfreader.ai

/**
 * Where the pictures of a summary go. One rule: a figure is shown once, directly after the first text that
 * refers to it. Nothing that the summary does not refer to is added.
 */
object FigureRefs {
    private const val NUM = "\\d+(?:[.\\-–]\\d+)*"
    private val marker = Regex("\\[\\[figure:\\s*([^\\]\\n]{1,20}?)\\s*]]", RegexOption.IGNORE_CASE)
    private val mention = Regex(
        "(?i)(?:(?:شکل|تصویر)(?:\\u200c?ها(?:ی)?)?|\\bfigures?|\\bfigs?\\.?)\\s*" +
            "($NUM(?:\\s*(?:و|،|,|and|&)\\s*$NUM)*)"
    )
    /** A line that holds nothing but a figure reference, e.g. "(شکل 6.16)". */
    private val loneRef = Regex(
        "^\\s*(?:[-*•]\\s*)?[(（]\\s*(?:(?:شکل|تصویر|[Ff]igure|[Ff]ig\\.?)\\s*$NUM\\s*[،,]?\\s*)+[)）]\\s*[.۔]?\\s*$"
    )

    private val equation = Regex(
        "(?i)(?:\\bequations?|\\beq\\.?|معادله(?:\\u200c?ها(?:ی)?)?|رابطه(?:\\u200c?ها(?:ی)?)?|فرمول(?:\\u200c?ها(?:ی)?)?)\\s*[(（]?\\s*($NUM)\\s*[)）]?"
    )

    /** The numbers of the equations that [text] refers to ("Equation 7.3", "معادله (۷.۳)"). */
    fun mentionedEquations(text: String): List<String> =
        equation.findAll(FigureCrop.digits(text)).map { label(it.groupValues[1]) }.distinct().toList()

    /** "۶-۸" and "6.8" are the same figure. */
    fun label(raw: String): String = FigureCrop.digits(raw.trim()).replace('-', '.').replace('–', '.')

    fun mentioned(text: String): List<String> = mention.findAll(FigureCrop.digits(text))
        .flatMap { m -> Regex(NUM).findAll(m.groupValues[1]).map { label(it.value) } }
        .distinct().toList()

    /** Rewrites the [[figure:]] markers of [markdown] according to the rule above. */
    fun place(markdown: String): String {
        val lines = ArrayList<String>()
        val wanted = ArrayList<Pair<Int, String>>() // line the model put a marker at -> label
        for (raw in markdown.split("\n")) {
            val found = marker.findAll(raw).map { label(it.groupValues[1]) }.toList()
            found.forEach { wanted.add(lines.size to it) }
            val rest = if (found.isEmpty()) raw else marker.replace(raw, "").trimEnd()
            if (found.isNotEmpty() && rest.isBlank()) continue
            lines.add(rest)
        }
        // A bare "(شکل X)" line becomes part of the sentence before it.
        var i = 0
        while (i < lines.size) {
            if (loneRef.matches(FigureCrop.digits(lines[i]))) {
                val labels = mentioned(lines[i])
                lines.removeAt(i)
                for (k in wanted.indices) if (wanted[k].first > i) wanted[k] = (wanted[k].first - 1) to wanted[k].second
                labels.forEach { wanted.add(i to it) }
            } else i++
        }
        // A figure the model asked for without naming it: name it at the end of the sentence it belongs to.
        for ((at, label) in wanted) {
            if (lines.any { label in mentioned(it) }) continue
            var k = minOf(at, lines.size) - 1
            while (k >= 0 && (lines[k].isBlank() || lines[k].startsWith("#") || lines[k].trimStart().startsWith("|"))) k--
            if (k < 0) continue
            val line = lines[k].trimEnd()
            val stop = if (line.isNotEmpty() && line.last() in ".!?؟۔:؛") line.last().toString() else ""
            val word = if (line.any { it.code in 0x0600..0x06FF }) "شکل" else "Figure"
            lines[k] = line.dropLast(stop.length).trimEnd() + " ($word $label)" + stop
        }
        // Each picture once, after the first line (or table) that names it.
        val after = HashMap<Int, MutableList<String>>()
        val done = HashSet<String>()
        for ((n, line) in lines.withIndex()) {
            if (line.startsWith("#")) continue
            for (label in mentioned(line)) {
                if (!done.add(label)) continue
                var end = n
                if (line.trimStart().startsWith("|")) {
                    while (end + 1 < lines.size && lines[end + 1].trimStart().startsWith("|")) end++
                }
                after.getOrPut(end) { mutableListOf() }.add(label)
            }
        }
        // An equation the text refers to by number is shown once, after the first line that names it.
        val equations = HashSet<String>()
        val eqAfter = HashMap<Int, MutableList<String>>()
        for ((n, line) in lines.withIndex()) {
            if (line.startsWith("#") || line.trimStart().startsWith("|")) continue
            for (label in mentionedEquations(line)) if (equations.add(label)) eqAfter.getOrPut(n) { mutableListOf() }.add(label)
        }
        val out = ArrayList<String>()
        for ((n, line) in lines.withIndex()) {
            out.add(line)
            after[n]?.forEach { out.add("[[figure: $it]]") }
            eqAfter[n]?.forEach { out.add("[[equation: $it]]") }
        }
        return out.joinToString("\n")
    }
}
