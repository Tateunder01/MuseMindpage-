package app.pdfreader.tts

import app.pdfreader.ai.PersianPolish

/**
 * Prepares Persian text for the speech engine.
 *
 * Without help the engine guesses the language from the characters it sees; English acronyms ("BFW", "P&ID"),
 * equipment tags ("P-125A"), Latin digits and symbols pull it towards an English accent. Here acronyms and tags are
 * spelled the way an Iranian reader would say them, digits become Persian digits, symbols become words, and the
 * "می شود / کتاب ها" spacing is fixed. Only the text sent to the voice changes; what is shown and highlighted does not.
 *
 * On top of that, technical prose is verbalised the way an engineer reads it aloud (all verified against real
 * screen recordings of pump-book translations):
 *  - a pronunciation dictionary with diacritics for terms the model otherwise gets wrong every time
 *    ("دبی" was always read "دُبِی", "سانتریفیوژ" two different ways in one page);
 *  - number + Latin unit in either visual order ("kPag 3000" and "3000 kPag") becomes spoken Persian
 *    ("سه‌هزار کیلوپاسکال گیج") instead of letter-by-letter and backwards;
 *  - figure/table references ("شکل 10.20") are read "شکل ده، بیست", never "ده ممیز بیست";
 *  - a Latin-only parenthesis ("مکش (suction)") is dropped, and a figure caption that repeats a reference
 *    already mentioned in the text is not read a second time.
 */
object PersianSpeech {
    private val letterNames = mapOf(
        'A' to "ای", 'B' to "بی", 'C' to "سی", 'D' to "دی", 'E' to "ای", 'F' to "اف", 'G' to "جی", 'H' to "اچ",
        'I' to "آی", 'J' to "جی", 'K' to "کی", 'L' to "ال", 'M' to "ام", 'N' to "ان", 'O' to "او", 'P' to "پی",
        'Q' to "کیو", 'R' to "آر", 'S' to "اس", 'T' to "تی", 'U' to "یو", 'V' to "وی", 'W' to "دبلیو", 'X' to "ایکس",
        'Y' to "وای", 'Z' to "زد",
    )

    /**
     * Terms whose bare spelling the voice misreads. Diacritics pin the vowels; the value is what is sent to the
     * engine, the page still shows the original word. Longest keys first so compounds win over their parts.
     */
    private val pronunciation: List<Pair<String, String>> = listOf(
        "حداقل" to "حَدّاقل",
        "حداکثر" to "حَدّاکثر",
        "کمینه" to "کمینه",
        "بیشینه" to "بیشینه",
        "دبی" to "دِبی",
        "سانتریفوژ" to "سانتریفیوژ",
        "سانتریفیوژ" to "سانتریفیوژ",
        "مکش" to "مَکش",
        "رانش" to "رانِش",
        "پروانه" to "پروانه",
        "کاویتاسیون" to "کاویتاسیون",
        "کوپلینگ" to "کوپلینگ",
        "یاتاقان" to "یاتاقان",
        "فلنج" to "فلنج",
        "گسکت" to "گسکِت",
        "ولو" to "ولو",
        "شیرفلکه" to "شیرفلکه",
        "هد" to "هِد",
        "توان" to "توان",
        "گشتاور" to "گشتاور",
        "ویسکوزیته" to "ویسکوزیته",
        "چگالی" to "چگالی",
        "گرانروی" to "گرانرَوی",
        "اصطکاک" to "اصطکاک",
        "افت فشار" to "اُفت فشار",
        "فشار گیج" to "فشار گیج",
        "آب‌بند" to "آب‌بند",
        "سیل مکانیکی" to "سیل مکانیکی",
        "روان‌کار" to "روان‌کار",
        "لوله‌کشی" to "لوله‌کشی",
        "اتصالات" to "اتّصالات",
        "زبری" to "زِبری",
        "رینولدز" to "رینولدز",
        "دارسی" to "دارسی",
        "برنولی" to "برنولی",
        "توربین" to "توربین",
        "کمپرسور" to "کمپرسور",
        "مبدل حرارتی" to "مبدّل حرارتی",
        "عایق" to "عایق",
        "خوردگی" to "خوردگی",
        "رسوب" to "رسوب",
        "ضربه قوچ" to "ضربه‌ی قوچ",
        "هواگیری" to "هواگیری",
        "راه‌اندازی" to "راه‌اندازی",
        "بهره‌برداری" to "بهره‌برداری",
        "نگهداری" to "نگهداری",
        "تعمیرات" to "تعمیرات",
    ).sortedByDescending { it.first.length }

    /** Latin units as printed in technical books -> how they are said. Case matters (kPa vs KPA). */
    private val units: List<Pair<String, String>> = listOf(
        "kPag" to "کیلوپاسکال گیج",
        "kPaG" to "کیلوپاسکال گیج",
        "kPaa" to "کیلوپاسکال مطلق",
        "kPa" to "کیلوپاسکال",
        "MPag" to "مگاپاسکال گیج",
        "MPa" to "مگاپاسکال",
        "psig" to "پی‌اس‌آی گیج",
        "psia" to "پی‌اس‌آی مطلق",
        "psi" to "پی‌اس‌آی",
        "bar" to "بار",
        "Pa" to "پاسکال",
        "m3/h" to "متر مکعب بر ساعت",
        "m³/h" to "متر مکعب بر ساعت",
        "L/min" to "لیتر بر دقیقه",
        "l/min" to "لیتر بر دقیقه",
        "m/s" to "متر بر ثانیه",
        "mm/s" to "میلی‌متر بر ثانیه",
        "rpm" to "دور بر دقیقه",
        "kW" to "کیلووات",
        "MW" to "مگاوات",
        "hp" to "اسب بخار",
        "kg/m3" to "کیلوگرم بر متر مکعب",
        "kg" to "کیلوگرم",
        "mm" to "میلی‌متر",
        "cm" to "سانتی‌متر",
        "in" to "اینچ",
        "ft" to "فوت",
        "m" to "متر",
        "L" to "لیتر",
        "cSt" to "سانتی‌استوک",
        "cP" to "سانتی‌پواز",
    ).sortedByDescending { it.first.length }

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
    private val percent = Regex("""(\d+(?:\.\d+)?)\s*%""")
    /** "(suction)", "(see Fig. 2)" — a parenthesis with no Persian in it is a gloss, not something to read aloud. */
    private val latinParen = Regex("""\(\s*[A-Za-z][A-Za-z0-9 ,\-/&.:;']{0,60}\)""")
    /** شکل/جدول/فصل/بخش/Fig./Table + dotted number, in Latin or Persian digits. */
    private val figureRef = Regex(
        """(شکل|جدول|فصل|بخش|نمودار|Fig\.?|Figure|Table)\s*([0-9۰-۹]+)(?:\.([0-9۰-۹]+))?"""
    )

    /** Short style direction placed before the text for Gemini TTS (not spoken). */
    fun styleDirection(): String =
        "با لحن طبیعی، گرم و روان یک گوینده‌ی ایرانی، با تلفظ و لهجه‌ی معیار فارسی تهران، مثل کتاب صوتی و با مکث‌های طبیعی بخوان. " +
            "فقط و دقیقاً همان کلمه‌هایی را که نوشته شده‌اند بخوان، به همان ترتیب: هیچ کلمه‌ای را اضافه، حذف، جابه‌جا یا با کلمه‌ی دیگری " +
            "(مثلاً با متضاد یا هم‌معنایش) عوض نکن. کلمه‌هایی مثل حداکثر و حداقل، یا بیشینه و کمینه را همان‌طور که آمده‌اند بخوان:"

    fun prepare(text: String): String {
        var s = text.replace("**", "").replace("__", "").replace('|', ' ').replace('#', ' ')
        s = url.replace(s, " ")
        s = PersianPolish.polish(s)
        s = dropLatinParentheses(s)
        s = dropRepeatedCaption(s)
        s = verbaliseFigureRefs(s)
        s = verbaliseUnits(s)
        s = applyPronunciation(s)
        s = repairSwappedLatin(s)
        s = ampersandAcronym.replace(s) {
            spell(it.groupValues[1]) + " اند " + spell(it.groupValues[2]) + plural(s, it, it.groupValues[3])
        }
        s = tag.replace(s) {
            val tail = it.groupValues[3]
            spell(it.groupValues[1]) + " " + it.groupValues[2] + (if (tail.isNotEmpty()) " " + spell(tail) else "")
        }
        s = acronym.replace(s) { spell(it.groupValues[1]) + plural(s, it, it.groupValues[2]) }
        s = percent.replace(s) { spokenNumber(it.groupValues[1]) + " درصد" }
        s = s.replace("°C", " درجه‌ی سانتی‌گراد").replace("°F", " درجه‌ی فارنهایت").replace("°", " درجه ")
        s = s.replace("&", " و ")
        s = sectionNumber.replace(s) { m -> m.value.split(".").joinToString("، ") { spokenNumber(it) } }
        s = decimal.replace(s) { spokenNumber(it.groupValues[1]) + " ممیز " + spokenDigits(it.groupValues[2]) }
        s = toPersianDigits(s)
        return s.replace(Regex("""[ \t]{2,}"""), " ").replace(Regex("""\s*\n\s*"""), " ").trim()
    }

    private fun dropLatinParentheses(s: String): String =
        latinParen.replace(s, " ")

    /**
     * A caption line ("شکل 10.18 پمپ‌های سری …") whose reference was already mentioned earlier in the same chunk
     * is the figure's title, not body text: reading it repeats the reference and breaks the sentence flow.
     * Only that caption segment (up to its sentence end) is removed, and only when the same reference appeared
     * before it, so a caption read on its own still gets read.
     */
    private fun dropRepeatedCaption(s: String): String {
        val refs = figureRef.findAll(s).toList()
        if (refs.size < 2) return s
        val seen = HashSet<String>()
        var out = s
        var shift = 0
        for (m in refs) {
            val key = m.groupValues[1].trimEnd('.') + " " + toLatinDigits(m.groupValues[2]) +
                if (m.groupValues[3].isNotEmpty()) "." + toLatinDigits(m.groupValues[3]) else ""
            val before = s.substring(0, m.range.first).trimEnd()
            val startsSegment = before.isEmpty() || before.last() in ".!?؟۔…\n"
            if (key in seen && startsSegment) {
                var end = m.range.last + 1
                while (end < s.length && s[end] !in ".!?؟۔…\n") end++
                if (end < s.length) end++
                val from = (m.range.first - shift).coerceIn(0, out.length)
                val to = (end - shift).coerceIn(from, out.length)
                out = out.removeRange(from, to)
                shift += end - m.range.first
            } else {
                seen += key
            }
        }
        return out
    }

    /** "شکل 10.20" -> "شکل ده، بیست"; "Fig. 6" -> "شکل شش". Never "ممیز" for a reference number. */
    private fun verbaliseFigureRefs(s: String): String = figureRef.replace(s) { m ->
        val kind = when (m.groupValues[1].trimEnd('.')) {
            "Fig", "Figure" -> "شکل"
            "Table" -> "جدول"
            else -> m.groupValues[1]
        }
        val main = spokenNumber(toLatinDigits(m.groupValues[2]))
        if (m.groupValues[3].isEmpty()) "$kind $main"
        else "$kind $main، " + spokenNumber(toLatinDigits(m.groupValues[3]))
    }

    /**
     * Number + unit in either order. PDF extraction of a Persian line often yields the visual order
     * ("kPag 3000"), so both orders are matched and always spoken number-first.
     */
    private fun verbaliseUnits(s0: String): String {
        var s = s0
        for ((unit, spoken) in units) {
            val u = Regex.escape(unit)
            val num = """([0-9۰-۹]+(?:[.,][0-9۰-۹]+)?)"""
            // "3000 kPag" / "۳۰۰۰ kPag"
            s = Regex(L + num + """\s*""" + u + R).replace(s) { spokenNumber(toLatinDigits(it.groupValues[1])) + " " + spoken }
            // "kPag 3000" (visual order from the PDF)
            s = Regex(L + u + """\s*""" + num + R).replace(s) { spokenNumber(toLatinDigits(it.groupValues[1])) + " " + spoken }
        }
        return s
    }

    private fun applyPronunciation(s0: String): String {
        var s = s0
        for ((word, spoken) in pronunciation) {
            if (word == spoken) continue
            // Whole word, but allow Persian suffixes glued on (دبی‌های، حداقلِ): only the stem is replaced.
            s = Regex("""(?<![\u0600-\u06FF])""" + Regex.escape(word) + """(?![\u0600-\u06FF])""")
                .replace(s, spoken)
            s = Regex("""(?<![\u0600-\u06FF])""" + Regex.escape(word) + """(?=[‌ِ])""")
                .replace(s, spoken)
        }
        return s
    }

    private val ones = arrayOf(
        "صفر", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه", "ده",
        "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده",
    )
    private val tens = arrayOf("", "", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود")
    private val hundreds = arrayOf("", "صد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد")

    /** "3000" -> "سه‌هزار", "2.5" -> "دو ممیز پنج", "10" -> "ده". Falls back to the digits for very large numbers. */
    internal fun spokenNumber(raw: String): String {
        val t = raw.replace(',', '.')
        val dot = t.indexOf('.')
        if (dot >= 0) {
            val whole = t.substring(0, dot).ifEmpty { "0" }
            val frac = t.substring(dot + 1)
            return spokenInt(whole) + " ممیز " + spokenDigits(frac)
        }
        return spokenInt(t)
    }

    private fun spokenDigits(digits: String): String =
        digits.map { c -> if (c in '0'..'9') ones[c - '0'] else c.toString() }.joinToString(" ")

    private fun spokenInt(raw: String): String {
        val n = raw.trimStart('0').ifEmpty { "0" }.toLongOrNull() ?: return raw
        if (n >= 1_000_000_000L) return raw
        if (n == 0L) return ones[0]
        val parts = ArrayList<String>()
        val scales = listOf(1_000_000L to "میلیون", 1_000L to "هزار")
        var rest = n
        for ((scale, name) in scales) {
            val q = rest / scale
            if (q > 0) {
                // "هزار" alone, not "یک هزار"; "سه‌هزار" is written joined.
                parts += if (q == 1L) name else spokenUnder1000(q.toInt()) + "‌" + name
                rest %= scale
            }
        }
        if (rest > 0) parts += spokenUnder1000(rest.toInt())
        return parts.joinToString(" و ")
    }

    private fun spokenUnder1000(n: Int): String {
        val parts = ArrayList<String>()
        if (n / 100 > 0) parts += hundreds[n / 100]
        val r = n % 100
        when {
            r in 1..19 -> parts += ones[r]
            r >= 20 -> {
                parts += tens[r / 10]
                if (r % 10 > 0) parts += ones[r % 10]
            }
        }
        return parts.joinToString(" و ")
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

    private fun toLatinDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            }
        )
        return sb.toString()
    }

    private fun toPersianDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(if (c in '0'..'9') ('\u06F0' + (c - '0')) else c)
        return sb.toString()
    }
}

/**
 * AI diacritisation, speech-only. The cleanup/translation request that already runs for a page is asked to
 * add vowel marks (اعراب) to ambiguous Persian words in context; no extra request is ever sent for this.
 * The marked text is harvested into a per-sentence cache and the display text is stored stripped, so what
 * the reader sees and highlights never changes. A marked sentence is only spoken when it is word-for-word
 * the display sentence once the marks are removed — if the model swapped, dropped or added a word
 * (حداقل/حداکثر), the marked version is rejected and the plain sentence + pronunciation dictionary is used.
 */
object PersianDiacritics {
    // Fathatan..sukun, superscript alef, and the Quranic annotation marks.
    private val marks = Regex("[\\u064B-\\u0652\\u0670\\u06D6-\\u06ED]")
    private val nonWord = Regex("[^\\u0600-\\u06FFa-zA-Z0-9]+")

    fun hasMarks(s: String): Boolean = marks.containsMatchIn(s)

    fun strip(s: String): String = marks.replace(s, "")

    /** Cache/comparison key: marks, punctuation, markdown and spacing differences do not matter. */
    fun normalizeKey(s: String): String =
        nonWord.replace(strip(s).replace('\u064A', '\u06CC').replace('\u0643', '\u06A9'), " ").trim().lowercase()

    fun sameWords(input: String, output: String): Boolean {
        val a = normalizeKey(input)
        return a.isNotEmpty() && a == normalizeKey(output)
    }

    /** The marked output if it is exactly the input plus vowel marks, else null (caller speaks the input). */
    fun validated(input: String, output: String): String? =
        if (hasMarks(output) && sameWords(input, output)) output.trim() else null
}
