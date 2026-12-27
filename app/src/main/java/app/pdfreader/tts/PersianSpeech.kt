package app.pdfreader.tts

import app.pdfreader.ai.PersianPolish

/**
 * Prepares Persian text for the speech engine.
 *
 * Without help the engine guesses the language from the characters it sees; English acronyms ("BFW", "P&ID"),
 * equipment tags ("P-125A"), Latin digits and symbols pull it towards an English accent. Here acronyms and tags are
 * spelled the way an Iranian reader would say them, digits become Persian digits, symbols become words, and the
 * "می شود / کتاب ها" spacing is fixed. Only the text sent to the voice changes; what is shown and highlighted does not.
 */
object PersianSpeech {
    private val letterNames = mapOf(
        'A' to "ای", 'B' to "بی", 'C' to "سی", 'D' to "دی", 'E' to "ای", 'F' to "اف", 'G' to "جی", 'H' to "اچ",
        'I' to "آی", 'J' to "جی", 'K' to "کی", 'L' to "ال", 'M' to "ام", 'N' to "ان", 'O' to "او", 'P' to "پی",
        'Q' to "کیو", 'R' to "آر", 'S' to "اس", 'T' to "تی", 'U' to "یو", 'V' to "وی", 'W' to "دبلیو", 'X' to "ایکس",
        'Y' to "وای", 'Z' to "زد",
    )

    private val url = Regex("""https?://\S+|www\.\S+""")
    // ASCII-only boundaries: \b also treats Persian letters as word characters, so "P&IDها" / "IDها" never matched.
    private const val L = "(?<![A-Za-z0-9])"
    private const val R = "(?![A-Za-z0-9])"
    private val ampersandAcronym = Regex(L + """([A-Z]{1,5})&([A-Z]{1,5})(s?)""" + R)
    private val swappedAmp = Regex(L + """([A-Za-z]{1,5})&([A-Za-z]{1,5})(s?)""" + R)
    /** Ampersand acronyms common in technical books; when one shows up reversed it is put right. */
    private val knownAmpAcronyms = setOf("P&ID", "R&D", "Q&A", "H&S", "M&E", "O&M", "S&P", "T&C", "B&W", "I&C", "E&I", "P&L", "R&R", "C&I")
    private val tag = Regex(L + """([A-Z]{1,4})-(\d{1,5})([A-Z]?)""" + R)
    private val acronym = Regex(L + """([A-Z]{2,6})(s?)""" + R)
    private val sectionNumber = Regex("""\d+(?:\.\d+){2,}""")
    private val decimal = Regex("""(\d+)\.(\d+)""")
    private val percent = Regex("""(\d)\s*%""")

    /** Short style direction placed before the text for Gemini TTS (not spoken). */
    fun styleDirection(): String =
        "با لحن طبیعی، گرم و روان یک گوینده‌ی ایرانی، با تلفظ و لهجه‌ی معیار فارسی تهران، مثل کتاب صوتی و با مکث‌های طبیعی بخوان. " +
            "فقط و دقیقاً همان کلمه‌هایی را که نوشته شده‌اند بخوان، به همان ترتیب: هیچ کلمه‌ای را اضافه، حذف، جابه‌جا یا با کلمه‌ی دیگری " +
            "(مثلاً با متضاد یا هم‌معنایش) عوض نکن. کلمه‌هایی مثل حداکثر و حداقل، یا بیشینه و کمینه را همان‌طور که آمده‌اند بخوان:"

    fun prepare(text: String): String {
        var s = text.replace("**", "").replace("__", "").replace('|', ' ').replace('#', ' ')
        s = url.replace(s, " ")
        s = PersianPolish.polish(s)
        s = repairSwappedLatin(s)
        s = ampersandAcronym.replace(s) {
            spell(it.groupValues[1]) + " اند " + spell(it.groupValues[2]) + plural(s, it, it.groupValues[3])
        }
        s = tag.replace(s) {
            val tail = it.groupValues[3]
            spell(it.groupValues[1]) + " " + it.groupValues[2] + (if (tail.isNotEmpty()) " " + spell(tail) else "")
        }
        s = acronym.replace(s) { spell(it.groupValues[1]) + plural(s, it, it.groupValues[2]) }
        s = percent.replace(s) { it.groupValues[1] + " درصد" }
        s = s.replace("°C", " درجه‌ی سانتی‌گراد").replace("°F", " درجه‌ی فارنهایت").replace("°", " درجه ")
        s = s.replace("&", " و ")
        s = sectionNumber.replace(s) { it.value.replace(".", "، ") }
        s = decimal.replace(s) { it.groupValues[1] + " ممیز " + it.groupValues[2] }
        s = toPersianDigits(s)
        return s.replace(Regex("""[ \t]{2,}"""), " ").replace(Regex("""\s*\n\s*"""), " ").trim()
    }

    /** English plural "s" -> Persian "‌ها"; a Persian suffix already glued to the acronym ("IDها") gets a half-space. */
    private fun plural(src: String, m: MatchResult, sGroup: String): String {
        if (sGroup.isNotEmpty()) return "‌ها"
        val next = src.getOrNull(m.range.last + 1)
        return if (next != null && next.code in 0x0600..0x06FF) "‌" else ""
    }

    /** "ID&P" / "DI&P" -> "P&ID": undo the reordering PDFium makes around a symbol inside a Persian line. */
    internal fun repairSwappedLatin(text: String): String {
        return swappedAmp.replace(text) { m ->
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            val plural = m.groupValues[3]
            val orig = (a + "&" + b).uppercase()
            val sides = (b + "&" + a).uppercase()
            val reversed = (a + "&" + b).reversed().uppercase()
            when {
                orig in knownAmpAcronyms -> m.value
                sides in knownAmpAcronyms -> b + "&" + a + plural
                reversed in knownAmpAcronyms -> (a + "&" + b).reversed() + plural
                else -> m.value
            }
        }
    }

    private fun spell(letters: String): String =
        letters.uppercase().map { letterNames[it] ?: it.toString() }.joinToString(" ")

    private fun toPersianDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(if (c in '0'..'9') ('\u06F0' + (c - '0')) else c)
        return sb.toString()
    }
}
