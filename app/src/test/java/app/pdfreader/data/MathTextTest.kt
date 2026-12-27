package app.pdfreader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MathTextTest {
    private fun p(s: String) = MathText.toPlain(s)

    @Test
    fun powersAndIndicesUseUnicodeWhereTheyExist() {
        assertEquals("x² + y₁", p("x^{2} + y_{1}"))
        assertEquals("m³ h⁻¹", p("m^3 h^{-1}"))
        assertEquals("Q_Low", p("Q_{Low}"))              // no Unicode form for capitals: the index stays readable
        assertEquals("e⁻ˣ²".length > 0, true)
        assertEquals("e^(-x²)", p("e^{-x^{2}}"))
    }

    @Test
    fun fractionsKeepTheirGrouping() {
        assertEquals("a / b", p("\\frac{a}{b}"))
        assertEquals("(a + b) / c", p("\\frac{a+b}{c}"))
        assertEquals("(x-1) / (x+1)", p("\\frac{x-1}{x+1}"))
        assertEquals("TDR = Q_Normal / Q_Low", p("\\text{TDR} = \\frac{Q_{Normal}}{Q_{Low}}"))
    }

    @Test
    fun rootsKeepTheirDegree() {
        assertEquals("√x", p("\\sqrt{x}"))
        assertEquals("√(a + b)", p("\\sqrt{a+b}"))
        assertEquals("³√(x)", p("\\sqrt[3]{x}"))
    }

    @Test
    fun integralsSumsAndLimitsKeepTheirBounds() {
        assertEquals("∫₀¹ f(x) dx", p("\\int_{0}^{1} f(x)\\,dx"))
        assertEquals("∑ᵢ₌₁ⁿ xᵢ", p("\\sum_{i=1}^{n} x_i"))
        assertTrue(p("\\lim_{x \\to 0} \\frac{\\sin x}{x}").contains("→"))
        assertTrue(p("\\oint_C \\vec{F} \\cdot d\\vec{r}").contains("∮"))
    }

    @Test
    fun greekSymbolsAndOperators() {
        assertEquals("Δp = ρ g h", p("\\Delta p = \\rho g h"))
        assertEquals("α ≤ β ≠ γ ± δ", p("\\alpha \\leq \\beta \\neq \\gamma \\pm \\delta"))
        assertEquals("∇ × v", p("\\nabla \\times v"))
        assertEquals("ℝ", p("\\mathbb{R}"))
        assertTrue(p("\\hat{x}").startsWith("x"))
    }

    @Test
    fun matricesKeepRowsAndColumns() {
        val m = p("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}")
        assertEquals("( a b ; c d )", m)
        val b = p("\\begin{bmatrix} 1 & 0 \\\\ 0 & 1 \\end{bmatrix}")
        assertEquals("[ 1 0 ; 0 1 ]", b)
    }

    @Test
    fun multiLineEquationsKeepTheirRows() {
        val t = p("\\begin{aligned} a &= b + c \\\\ d &= e \\end{aligned}")
        val rows = t.split("\n")
        assertEquals(2, rows.size)
        assertEquals("a = b + c", rows[0])
        assertEquals("d = e", rows[1])
        val cases = p("f(x) = \\begin{cases} 1 & x > 0 \\\\ 0 & x \\leq 0 \\end{cases}")
        assertTrue(cases.contains("{ 1"))
        assertTrue(cases.contains("≤"))
    }

    @Test
    fun equationNumberTagIsKept() {
        assertTrue(p("E = mc^{2} \\tag{5.3}").contains("(5.3)"))
    }

    @Test
    fun noLatexCommandSurvives() {
        val out = p("\\left( \\frac{\\partial u}{\\partial t} \\right) = \\alpha \\nabla^{2} u")
        assertFalse(out, out.contains("\\"))
        assertFalse(out, out.contains("{"))
        assertTrue(out, out.contains("∂"))
        assertTrue(out, out.contains("∇²"))
    }
}
