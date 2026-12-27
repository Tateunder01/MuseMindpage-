package app.pdfreader.data

/**
 * LaTeX -> structured Unicode text for the PDF (which is drawn as plain text and has no math renderer).
 * It keeps the structure of an equation instead of flattening it: exponents and indices (Unicode where a Unicode form
 * exists, otherwise ^(...) / _(...)), fractions, roots with their degree, integrals / sums / products with their
 * limits, matrices, cases and multi-line (aligned) equations, Greek letters, accents and operators.
 * Rows of a multi-line equation are separated by "\n". Pure Kotlin so it can be unit-tested.
 */
internal object MathText {
    private val greek = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ",
        "eta" to "η", "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ",
        "nu" to "ν", "xi" to "ξ", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς",
        "tau" to "τ", "upsilon" to "υ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ",
        "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    )

    private val symbols = mapOf(
        "times" to "×", "cdot" to "·", "pm" to "±", "mp" to "∓", "div" to "÷", "ast" to "∗", "star" to "⋆", "circ" to "∘",
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "approx" to "≈", "equiv" to "≡",
        "sim" to "∼", "simeq" to "≃", "cong" to "≅", "propto" to "∝", "ll" to "≪", "gg" to "≫", "infty" to "∞",
        "partial" to "∂", "nabla" to "∇", "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒",
        "Leftarrow" to "⇐", "leftrightarrow" to "↔", "Leftrightarrow" to "⇔", "mapsto" to "↦", "uparrow" to "↑", "downarrow" to "↓",
        "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇",
        "cup" to "∪", "cap" to "∩", "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬",
        "land" to "∧", "lor" to "∨", "wedge" to "∧", "vee" to "∨", "ldots" to "…", "cdots" to "⋯", "dots" to "…", "vdots" to "⋮",
        "ddots" to "⋱", "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "otimes" to "⊗", "oplus" to "⊕", "ominus" to "⊖",
        "hbar" to "ħ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ", "aleph" to "ℵ", "prime" to "′", "degree" to "°",
        "sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫", "iint" to "∬", "iiint" to "∭", "oint" to "∮",
        "langle" to "⟨", "rangle" to "⟩", "lceil" to "⌈", "rceil" to "⌉", "lfloor" to "⌊", "rfloor" to "⌋",
        "lbrace" to "{", "rbrace" to "}", "vert" to "|", "Vert" to "‖", "backslash" to "\\", "dagger" to "†",
        "quad" to "  ", "qquad" to "    ", "," to " ", ";" to " ", ":" to " ", "!" to "", " " to " ",
        "%" to "%", "&" to "&", "#" to "#", "$" to "$", "_" to "_", "{" to "{", "}" to "}", "|" to "‖",
    )

    private val functions = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "log", "ln", "lg", "exp",
        "lim", "max", "min", "sup", "inf", "det", "dim", "ker", "arg", "gcd", "mod", "Pr", "deg",
    )

    private val textCommands = setOf("text", "mathrm", "mathbf", "mathit", "textbf", "textit", "operatorname", "mbox", "boldsymbol", "bm", "mathsf", "mathtt", "mathcal", "mathscr", "mathfrak")

    private val blackboard = mapOf("R" to "ℝ", "N" to "ℕ", "Z" to "ℤ", "Q" to "ℚ", "C" to "ℂ", "P" to "ℙ", "E" to "𝔼")

    private val accents = mapOf(
        "hat" to "\u0302", "widehat" to "\u0302", "bar" to "\u0304", "overline" to "\u0304", "vec" to "\u20D7", "dot" to "\u0307",
        "ddot" to "\u0308", "tilde" to "\u0303", "widetilde" to "\u0303", "acute" to "\u0301", "grave" to "\u0300", "check" to "\u030C",
    )

    private val sup = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '−' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ', 'e' to 'ᵉ', 'f' to 'ᶠ', 'g' to 'ᵍ', 'h' to 'ʰ', 'i' to 'ⁱ', 'j' to 'ʲ',
        'k' to 'ᵏ', 'l' to 'ˡ', 'm' to 'ᵐ', 'n' to 'ⁿ', 'o' to 'ᵒ', 'p' to 'ᵖ', 'r' to 'ʳ', 's' to 'ˢ', 't' to 'ᵗ', 'u' to 'ᵘ',
        'v' to 'ᵛ', 'w' to 'ʷ', 'x' to 'ˣ', 'y' to 'ʸ', 'z' to 'ᶻ',
    )

    private val sub = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '−' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ',
        'p' to 'ₚ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ',
    )

    /** Converts a LaTeX fragment (without its $ signs). Rows of multi-line equations are separated by "\n". */
    fun toPlain(src: String): String {
        val out = Parser(src).parse()
        return out.lines().joinToString("\n") { it.replace(Regex("[ \\t]{2,}"), " ").trim() }.trim('\n')
    }

    private fun script(text: String, map: Map<Char, Char>, mark: Char): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        if (t.all { map.containsKey(it) }) return t.map { map.getValue(it) }.joinToString("")
        val simple = t.all { it.isLetterOrDigit() || it == '.' }
        return if (simple) "$mark$t" else "$mark($t)"
    }

    private class Parser(val s: String) {
        var i = 0

        fun parse(): String = seq(null)

        /** Reads until the end or until the closing [stop] char of a group (not consumed). */
        private fun seq(stop: Char?): String {
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                if (stop != null && c == stop) break
                when (c) {
                    '\\' -> sb.append(command())
                    '{' -> { i++; sb.append(seq('}')); if (i < s.length) i++ }
                    '}' -> i++
                    '^' -> { i++; sb.append(script(arg(), sup, '^')) }
                    '_' -> { i++; sb.append(script(arg(), sub, '_')) }
                    '&' -> { i++; sb.append("  ") }
                    '~' -> { i++; sb.append(' ') }
                    '$' -> i++
                    else -> { sb.append(c); i++ }
                }
            }
            return sb.toString()
        }

        /** One argument: a {group}, a command, or a single character. Returns it already converted. */
        fun arg(): String {
            while (i < s.length && s[i] == ' ') i++
            if (i >= s.length) return ""
            val c = s[i]
            return when (c) {
                '{' -> { i++; val r = seq('}'); if (i < s.length) i++; r }
                '\\' -> command()
                else -> { i++; c.toString() }
            }
        }

        private fun optional(): String? {
            var j = i
            while (j < s.length && s[j] == ' ') j++
            if (j >= s.length || s[j] != '[') return null
            val end = s.indexOf(']', j)
            if (end < 0) return null
            i = end + 1
            return Parser(s.substring(j + 1, end)).parse()
        }

        private fun wrap(t: String): String {
            val x = t.trim()
            return if (x.length <= 1 || x.none { it == ' ' || it == '+' || it == '-' || it == '−' || it == '=' || it == '/' || it == '(' || it == '×' || it == '·' }) x else "($x)"
        }

        private fun command(): String {
            i++ // backslash
            if (i >= s.length) return ""
            if (!s[i].isLetter()) {
                val c = s[i]
                i++
                if (c == '\\') return "\n"
                return symbols[c.toString()] ?: c.toString()
            }
            val st = i
            while (i < s.length && s[i].isLetter()) i++
            val name = s.substring(st, i)
            // a space after a command name belongs to the command
            val spaceAfter = i < s.length && s[i] == ' '
            if (spaceAfter) i++
            return when {
                name == "frac" || name == "dfrac" || name == "tfrac" || name == "cfrac" -> {
                    val a = arg(); val b = arg()
                    val x = a.trim(); val y = b.trim()
                    // simple operands: "a / b"; compound operands keep their grouping: "(a + b) / (c)"
                    if (x.contains('\n') || y.contains('\n')) "($x) / ($y)" else wrap(x) + " / " + wrap(y)
                }
                name == "binom" -> { val a = arg(); val b = arg(); "C($a, $b)" }
                name == "sqrt" -> {
                    val n = optional()
                    val a = arg().trim()
                    val body = if (a.length <= 1) a else "($a)"
                    val root = if (n == null) "√" else (script(n, sup, '^') + "√")
                    root + body
                }
                name == "left" || name == "right" || name == "big" || name == "Big" || name == "bigg" || name == "Bigg" ||
                    name == "displaystyle" || name == "textstyle" || name == "limits" || name == "nolimits" -> {
                    // \left( \right) etc.: the delimiter that follows is kept; \left. / \right. is nothing
                    if (i < s.length && s[i] == '.') { i++; "" } else ""
                }
                name == "mathbb" -> { val a = arg().trim(); blackboard[a] ?: a }
                name in textCommands -> arg()
                name in accents -> { val a = arg().trim(); if (a.isEmpty()) "" else a.first().toString() + accents.getValue(name) + a.drop(1) }
                name == "underbrace" || name == "overbrace" || name == "underline" || name == "boxed" || name == "cancel" -> arg()
                name == "begin" -> environment()
                name == "end" -> { arg(); "" }
                name == "tag" || name == "label" -> { val a = arg(); if (name == "tag") "   ($a)" else "" }
                name == "lim" -> "lim"
                name in functions -> name + (if (spaceAfter) " " else "")
                name == "pmod" -> { val a = arg(); " (mod $a)" }
                name == "bmod" -> " mod "
                name in greek -> greek.getValue(name) + (if (spaceAfter) " " else "")
                name in symbols -> symbols.getValue(name) + (if (spaceAfter && name.length > 1 && !symbols.getValue(name).isBlank()) " " else "")
                else -> name // unknown command: the word only
            }
        }

        private fun environment(): String {
            val envName = run {
                while (i < s.length && s[i] == ' ') i++
                if (i < s.length && s[i] == '{') {
                    val end = s.indexOf('}', i)
                    if (end < 0) return ""
                    val n = s.substring(i + 1, end)
                    i = end + 1
                    n
                } else return ""
            }
            val endTag = "\\end{$envName}"
            val endAt = s.indexOf(endTag, i)
            val body = if (endAt < 0) s.substring(i) else s.substring(i, endAt)
            i = if (endAt < 0) s.length else endAt + endTag.length
            // array / tabular have a column spec as first argument: {ccc}
            var content = body
            if (envName.startsWith("array") || envName.startsWith("tabular")) {
                val m = Regex("^\\s*\\{[^}]*}").find(content)
                if (m != null) content = content.substring(m.value.length)
            }
            val rows = splitRows(content).map { row -> splitCells(row).map { Parser(it).parse().trim() } }
            val base = envName.removeSuffix("*")
            return when (base) {
                "matrix", "array", "tabular", "smallmatrix" -> grid(rows, "", "")
                "pmatrix" -> grid(rows, "(", ")")
                "bmatrix" -> grid(rows, "[", "]")
                "Bmatrix" -> grid(rows, "{", "}")
                "vmatrix" -> grid(rows, "|", "|")
                "Vmatrix" -> grid(rows, "‖", "‖")
                "cases" -> rows.joinToString("\n") { r -> "{ " + r.joinToString("   ") { it } }
                else -> rows.joinToString("\n") { r -> r.joinToString("  ") { it } } // aligned, align, split, gather, equation
            }
        }

        /** A matrix on one line: "[a b ; c d]", rows separated by ";" so the row structure stays readable. */
        private fun grid(rows: List<List<String>>, open: String, close: String): String =
            open + " " + rows.joinToString(" ; ") { r -> r.joinToString("  ") } + " " + close

        private fun splitRows(t: String): List<String> {
            val rows = ArrayList<String>()
            var depth = 0
            var cur = StringBuilder()
            var k = 0
            while (k < t.length) {
                val c = t[k]
                if (c == '{') depth++
                if (c == '}') depth--
                if (c == '\\' && k + 1 < t.length && t[k + 1] == '\\' && depth == 0) {
                    rows += cur.toString(); cur = StringBuilder(); k += 2; continue
                }
                cur.append(c); k++
            }
            if (cur.isNotBlank()) rows += cur.toString()
            return rows.filter { it.isNotBlank() }
        }

        private fun splitCells(row: String): List<String> {
            val cells = ArrayList<String>()
            var depth = 0
            val cur = StringBuilder()
            for ((k, c) in row.withIndex()) {
                if (c == '{') depth++
                if (c == '}') depth--
                if (c == '&' && depth == 0 && (k == 0 || row[k - 1] != '\\')) { cells += cur.toString(); cur.setLength(0) } else cur.append(c)
            }
            cells += cur.toString()
            return cells
        }
    }
}
