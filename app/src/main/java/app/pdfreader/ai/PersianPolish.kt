package app.pdfreader.ai

/**
 * Typographic clean-up for Persian translations. Machine translation (Google especially) returns "می شود",
 * "کتاب ها", "خانه ی" and Latin punctuation inside Persian sentences. That looks wrong, and a text-to-speech
 * engine reads the loose "می" / "ها" as separate words, which is a big part of the unnatural, foreign-sounding voice.
 * Every rule is idempotent and only touches Persian-script text; Latin text, numbers and Markdown tables are left alone.
 */
object PersianPolish {
    private const val ZWNJ = '\u200C'

    // Persian letters that do not join to the letter after them: a suffix is written directly after them.
    private const val NON_JOINERS = "اآدذرزژو"

    private val miPrefix = Regex("""(?<![\u0600-\u06FF\u200C])(ن?می)[ \t]+(?=[\u0600-\u06FF])""")
    private val suffix = Regex("""(?<=[\u0600-\u06FF])[ \t](هایی|های|ها|ترین|تر|ای|ایی)(?![\u0600-\u06FF])""")
    private val yaAfterHe = Regex("""(?<=ه)[ \t]ی(?![\u0600-\u06FF])""")
    private val commaAfterPersian = Regex("""(?<=[\u0600-\u06FF]),""")
    private val questionAfterPersian = Regex("""(?<=[\u0600-\u06FF])\?""")
    private val semicolonAfterPersian = Regex("""(?<=[\u0600-\u06FF]);""")
    private val hasPersian = Regex("""[\u0600-\u06FF]""")

    fun polishIfPersian(text: String, targetLang: String): String =
        if (targetLang.equals("fa", ignoreCase = true)) polish(text) else text

    fun polish(text: String): String {
        if (text.isBlank() || !hasPersian.containsMatchIn(text)) return text
        return text.lines().joinToString("\n") { line ->
            if (line.trimStart().startsWith("|") || !hasPersian.containsMatchIn(line)) line else polishLine(line)
        }
    }

    private fun polishLine(line: String): String {
        var s = line.replace('\u064A', '\u06CC').replace('\u0643', '\u06A9')
        s = miPrefix.replace(s) { "${it.groupValues[1]}$ZWNJ" }
        val joined = s
        s = suffix.replace(joined) { m ->
            val prev = joined[m.range.first - 1]
            if (prev in NON_JOINERS) m.groupValues[1] else "$ZWNJ${m.groupValues[1]}"
        }
        s = yaAfterHe.replace(s, "$ZWNJ" + "ی")
        s = commaAfterPersian.replace(s, "،")
        s = questionAfterPersian.replace(s, "؟")
        s = semicolonAfterPersian.replace(s, "؛")
        return s
    }
}
