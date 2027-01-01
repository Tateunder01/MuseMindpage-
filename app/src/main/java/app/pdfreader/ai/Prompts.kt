package app.pdfreader.ai

object Prompts {
    const val NO_TEXT = "[[NO_TEXT]]"

    private fun hint(s: ReadingSettings) =
        if (s.profile == ReadingProfile.GENERAL && s.customInstruction.isBlank()) ""
        else {
            val h = if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else s.profile.hint
            if (h.isBlank()) "" else "\nNote: $h"
        }

    /**
     * Harakat ride in the SAME cleanup/translation request (no extra AI call): only ambiguous Persian
     * words are marked, from their meaning here. The app harvests the marks for speech and strips
     * them from the displayed text; a version whose words differ from the display text is rejected.
     */
    private fun harakatRule(s: ReadingSettings): String =
        if (!s.aiTypedTextCleanup) ""
        else "\nHARAKAT (only in Persian text): add Persian vowel marks (اعراب: َ ِ ُ ّ) ONLY to words whose pronunciation is ambiguous for a speech engine, chosen from their meaning in this sentence: words such as حداقل/حداکثر and دبی, names of people and places, ezafe, and technical terms. Do not mark every word. Never add, remove, reorder or rewrite any word or punctuation for this; marks only."

    private fun srcName(s: ReadingSettings) =
        if (s.sourceLanguage == "auto") "auto-detect source language"
        else Languages.byCode(s.sourceLanguage).english

    private fun tgtName(s: ReadingSettings) = Languages.byCode(s.targetLanguage).english

    /** Extra quality rules that matter most for Persian; empty for other target languages. */
    private fun qualityRules(s: ReadingSettings): String =
        if (s.targetLanguage != "fa") ""
        else """
                15. PERSIAN QUALITY (very important): write fluent, natural, idiomatic Iranian Persian, the way a skilled technical translator would, never word-for-word. Re-order clauses so every sentence reads naturally in Persian and avoid clumsy passive constructions. Use the Persian terms that Iranian university textbooks use; when a technical term has no common Persian equivalent keep the English term in Latin letters instead of inventing one, and give the English in parentheses only the first time a less familiar Persian term appears. Use ONE consistent Persian term for each concept across the whole text. Use correct Persian typography: half-space (ZWNJ) in می‌شود، نمی‌توان، کتاب‌ها، خانه‌ی; Persian punctuation ، ؛ ؟ and « » for quotation marks. Keep Latin acronyms and equipment tags unchanged (P&ID, BFW, P-125A). Register: clear, neutral textbook Persian, neither colloquial nor archaic.
        """.trimEnd()

    fun buildExtract(s: ReadingSettings, jpeg: ByteArray): AiRequest {
        val prompt = """
            Extract running body text from this document page image in its original language (${srcName(s)}).
            Keep: main narrative paragraphs, definitions, numbered lists, boxed notes and equations. Do not transcribe tables (the app inserts them as pictures); keep their captions.
            Remove: headers/footers, book title banners, page numbers (Arabic or Roman such as xxiv, xiv), 
            standalone section titles like "Preface", "Contents" when they appear alone with a page number, 
            repeated running headers, publisher download/license notices (e.g. Wiley, InDesign .indd timestamps).
            Keep: figure/table captions that explain content, equations, tables as Markdown, meaningful diagram labels that are part of the teaching text.
            Format: join broken lines, blank line between paragraphs.
            If the page has no substantial readable text (empty scan / pure photo), output exactly: $NO_TEXT
            Output ONLY the extracted text.
        """.trimIndent()
        return AiRequest(prompt = prompt, imageJpeg = jpeg, task = AiTask.EXTRACT)
    }

    /**
     * "Re-read the page": the model SEES the page image and returns the complete, correct reading text. The on-device
     * OCR text is only a draft (it misses headings / bullets / whole paragraphs and has typos), so the image wins.
     */
    fun buildVisionReread(s: ReadingSettings, draft: String, jpeg: ByteArray): AiRequest {
        val prompt = """
            You are a meticulous proof-reader. The attached image is ONE page of a book (language: ${srcName(s)}).
            Read the page yourself and write out the COMPLETE text that a person should hear when the page is read aloud.
            A rough on-device OCR draft is given only as a hint: it may MISS headings, bullet items, numbered items,
            definitions or whole paragraphs, and contains typos. Trust the IMAGE, not the draft.

            INCLUDE every piece of real content, in natural reading order (for right-to-left text: top to bottom,
            right to left): headings and bold lead-ins (e.g. a bullet "● Title: sentence"), every paragraph, every
            numbered / bulleted item, definitions, quotations, law article references that are part of a sentence,
            equations and tables (as Markdown tables). Do not skip anything because it looks small or like a list.
            Footnotes at the bottom of the page: keep them, as separate short paragraphs at the very end.

            LEAVE OUT (never write): running headers/footers, page numbers (also in Persian/Arabic digits), rotated or
            vertical side tabs / chapter bars at the page edge, book-title strips, channel / watermark stamps such as
            "@name-@name", URLs of download channels, publisher/download notices, decorative bullets and dot leaders.

            FIX: OCR errors and broken words, joined line breaks inside a paragraph, a blank line between paragraphs.
            Persian typography: correct letters (ی/ک, not ي/ك), half-space (ZWNJ) in می‌شود، کتاب‌ها، بهنفع where the
            page shows it, Persian punctuation ، ؛ ؟ « ». Keep numbers exactly as printed.
            NEVER translate, summarize, paraphrase, explain or invent text that is not on the page.

            If the page has no readable body text, output exactly: $NO_TEXT
            OUTPUT: only the page text, nothing else (no preface, no code fences).

            OCR DRAFT (may be incomplete or wrong):
            ${draft}
        """.trimIndent()
        return AiRequest(prompt = prompt, imageJpeg = jpeg, task = AiTask.EXTRACT)
    }

    fun buildOcrRepair(s: ReadingSettings, text: String): AiRequest {
        val prompt = """
            You prepare page text for translation, read-aloud, and study tools.
            Source language: ${srcName(s)}. Work ONLY on the text below.

            A) DELETE PUBLISHER / DOWNLOAD NOISE (always)
            Remove any of: publisher / digital-library names (e.g. Wiley Online Library), Creative Commons notices,
            "Downloaded from…", licensee or institution names stamped on the page, user-name watermarks,
            bracketed download dates, .indd paths, "Terms and Conditions", "permission from the publisher",
            and other non-book chrome glued into the text.

            B) FIX OCR / LAYOUT
            - Fix clear OCR errors, join hyphenated breaks, blank line between real paragraphs.
            - Do NOT translate, summarize, paraphrase, or invent missing body content.

            C) TABLES (critical for engineering books)
            - If the page has a comparison/traits table (e.g. Trait | PFD | P&ID, Group | Shown | Not shown),
              rebuild it as ONE clean GitHub-Flavored Markdown table:
                | header1 | header2 | header3 |
                | --- | --- | --- |
                | cell | cell | cell |
            - Put each logical row on its own Markdown row. Nested bullet lists may stay inside a cell.
            - Never interleave left/middle/right columns into one prose paragraph.
            - Keep numbers, tags, and short codes unchanged.
            - A table with no ruling lines is still a table: rows are the lines, columns are the vertical alignments of the cells.
            - A cell that spans several columns: write its text once and put the single character < in each cell it covers to the right;
              a cell that spans several rows: put the single character ^ in each cell below it. Never drop a row or a column.
            - A table that continues from the previous page: start with the repeated header row if the page prints it, otherwise
              with its first row; never add rows that are not on this page.

            D) KEEP
            Body paragraphs, real headings, technical terms, equipment tags, units, formulas,
            useful figure/table captions, real glossary headwords.

            E) REMOVE PAGE FURNITURE
            Running headers/footers, standalone page numbers, decorative dot leaders only.

            OUTPUT: same language, ONLY cleaned text. If nothing remains: $NO_TEXT${harakatRule(s)}

            TEXT:
            $text
        """.trimIndent()
        return AiRequest(prompt = prompt, task = AiTask.EXTRACT)
    }

    /** Cleanup for selectable (typed) PDF text layer — same goals as OCR repair. */
    fun buildTypedTextCleanup(s: ReadingSettings, text: String): AiRequest = buildOcrRepair(s, text)

    fun buildClean(s: ReadingSettings, text: String): AiRequest {
        val prompt = """
            Clean structure of this page text layer: join hyphenated words/lines broken by layout, separate paragraphs with blank lines, keep tables as GitHub-flavored Markdown tables.
            Remove: headers/footers, page numbers (Arabic or Roman), standalone titles like Preface/Contents with only a page number,
            publisher download/copyright notices, .indd timestamps.
            Keep: real body text, tables, equations, and informative figure/table captions.
            Keep original language (${srcName(s)}). Never rephrase or summarize.
            If nothing readable remains, output: $NO_TEXT
            Output ONLY cleaned text.

            TEXT:
            $text
        """.trimIndent()
        return AiRequest(prompt = prompt, task = AiTask.EXTRACT)
    }

    /**
     * Smart Highlight: ask for the passages worth studying, as EXACT excerpts with an importance score.
     * "score" is requested first so the answer can be read even if it is cut off or slightly malformed.
     */
    fun smartHighlight(pageText: String): AiRequest {
        val prompt = """
            You are a study assistant. Pick the passages a student should highlight on ONE page of a book or paper, and rate how important each one is.

            HARD RULES
            1. Every "text" must be copied EXACTLY from the page text below: same language, same words, same spelling, same order. Never rewrite, shorten with "...", translate, summarize, merge two places, or invent text. Line breaks and hyphenation inside a passage may be ignored, but the words themselves must be the original words.
            2. A passage is one or two sentences, or one formula / specification line (normally 40 to 300 characters). Never highlight a whole paragraph when only one or two sentences matter.
            3. No duplicates and no overlapping passages.
            4. The page may be in any language; keep the original language.

            PRIORITIZE: fundamental definitions; core concepts and principles; important technical explanations; key conclusions; critical warnings and exceptions; important formulas and equations; numerical values and technical specifications that are essential to understanding the subject.
            AVOID: repeated explanations; unimportant introductory sentences; decorative or irrelevant text; generic filler sentences; headers, footers, page numbers, figure captions and text inside diagrams.

            HOW MANY: decide from the density and importance of the page. A light page may have 1 to 3 passages, a dense page up to about 15. If nothing is worth highlighting return an empty array. Do not force a fixed number.

            SCORES
            1 = minor useful information
            2 = useful supporting information
            3 = important concept
            4 = very important information
            5 = critical information that must not be missed
            Use the whole range; most passages should NOT be 5.

            OUTPUT: ONLY a JSON array, with no markdown fences and no commentary. Each element has exactly this shape, "score" first:
            [{"score": 4, "text": "exact excerpt from the page"}]
            Escape double quotes and backslashes inside "text" as JSON requires.

            PAGE TEXT:
            <<<
            $pageText
            >>>
        """.trimIndent()
        return AiRequest(prompt = prompt, task = AiTask.HIGHLIGHT, maxOutputTokens = 8192)
    }

    fun buildText(task: AiTask, s: ReadingSettings, text: String): AiRequest {
        val tgt = tgtName(s)
        val body = when (task) {
            AiTask.TRANSLATE -> """
                Translate the following document page text from ${srcName(s)} into $tgt.
                RULES:
                1. This is ONE complete page. Translate the entire input in ONE pass as a continuous document. Do NOT split it into independent segments, numbered blocks, or separate mini-translations. Never add internal segment markers such as [[1]].
                2. Keep the original page structure exactly: preserve the order of blocks, paragraph boundaries, blank lines, indentation where meaningful, and list nesting. Never merge the whole page into a single block and never split one paragraph into unrelated blocks.
                3. ALWAYS keep numbered section/subsection headings (e.g. '3.2 Ownership Block', '2.7 Tracking Changes in P&IDs'). If the source marks a heading with **...**, preserve that bold marker. If a clearly standalone numbered line is a title followed by explanatory prose, output the ENTIRE title line in **bold** on its own line; put the following explanation in a new paragraph. Do not convert a section heading into a list item.
                4. STRUCTURE IS DATA — preserve it:
                   - TABLES ARE NOT TRANSCRIBED: every numbered table is cut out of the book as a picture by the app. Do NOT write any row or cell of a table and never output a Markdown table. Keep only the table's caption line (e.g. «جدول 8.1 ...») and every sentence of the body that mentions the table.
                   - Preserve equations, inline math, code blocks, lists, headings, in-text figure/table references and real tables.
                   - EXCLUDE figure/illustration captions (the descriptive text directly below or beside a figure), and EXCLUDE text that belongs inside diagrams, charts, P&ID drawings, schematics or images (instrument tags, callouts, arrows, legend labels, split-range labels and isolated diagram values). These are not part of the main body text requested by the reader.
                   - Do NOT remove a sentence in the body merely because it refers to a figure, e.g. “as shown in Figure 5.23”. ALWAYS keep the in-text figure/table number (translate “Figure 5.23” → «شکل 5.23» / keep the number). The table itself is inserted by the app as a picture; do not transcribe it.
                   - Never turn ordinary prose into a table.
                5. Keep paragraph boundaries and original reading order, including multi-column pages. Put exactly one blank line between separate paragraphs.
                6. FORMAT TITLES: render every clear standalone chapter title, section heading, subsection heading, and table heading in Markdown bold (**heading**). Keep each heading on its own line, followed by exactly one blank line and then its body paragraph. A heading must never share a line or paragraph with the text that follows it. Preserve existing heading levels and hierarchy as closely as the extracted text allows. Do not bold ordinary sentences just because they begin a paragraph.
                7. Omit only obvious running headers/footers, isolated page numbers, publisher/legal boilerplate, figure captions, and text that belongs to diagrams/illustrations. Do not omit main-body sentences, technical labels used in prose, table content, or content merely because it is short.
                8. Keep numbers, units, formulas, acronyms and equipment tags intact. Do not change numeric values or units. Preserve superscript/subscript characters exactly when present. Do NOT rewrite units as LaTeX or caret notation (for example, do not turn “m³ h⁻¹” into “m^3 h^{-1}”). Keep Latin technical expressions in their original left-to-right order.
                9. Before finalizing, check the translation against the input in order: every main-body paragraph, heading, bullet, numbered item, equation, and table row must have a corresponding translated element. Do not translate figure captions or text embedded in diagrams/illustrations. Do not add explanations about omitted material.
                10. Translate all readable MAIN-BODY content that carries meaning. Do not summarize, omit body sentences, reorder content, or invent content. The only intentional omissions are figure captions and text embedded in diagrams/illustrations as specified above.
                11. Return clean Markdown only: preserve **bold**, *italic*, lists, headings and table layout (keep the merged-cell markers < and ^ exactly as they are, translate only the text cells); do not wrap the entire answer in a code block.
                12. NEVER output words that live inside a picture or table, in any form: no axis labels, no symbol or part names, no list of cells joined with "|" or commas, no scale values. The reader sees the picture itself.
                13. A sentence interrupted by a figure, table, caption, footnote or page header is ONE sentence: translate it completely and continue it. Never end a sentence with "..." unless the source does.
                14. A numbered heading (like 11.6.2) is alone on its own line; its text starts in a new paragraph.
${qualityRules(s)}${harakatRule(s)}
                Output ONLY the translation.
            """.trimIndent()
            AiTask.EXPLAIN ->
                "Explain the text below in $tgt clearly: define key terms first, then explain main concepts step-by-step. Output only explanation."
            AiTask.SUMMARIZE ->
                "Summarize the text below in $tgt as 4-8 clear, concise bullet points. Output only summary."
            AiTask.EXTRACT, AiTask.TTS, AiTask.HIGHLIGHT -> ""
        }
        return AiRequest(prompt = "$body${hint(s)}\n\nTEXT:\n$text", task = task)
    }

    fun buildSegments(s: ReadingSettings, segments: List<String>): AiRequest {
        val tgt = tgtName(s)
        val body = StringBuilder()
        segments.forEachIndexed { i, t -> body.append("[[").append(i + 1).append("]]\n").append(t).append("\n\n") }
        val prompt = "Translate each numbered segment below into $tgt. " +
            "Output EXACTLY ${segments.size} blocks in the same order. Each block MUST start with a line containing only [[N]] where N is the segment number. " +
            "Never merge, split, or skip segments. " +
            "Omit page numbers, Roman numerals, bare running headers, and copyright/publisher lines. " +
            "Keep table captions and technical labels (do not transcribe table rows; the app inserts tables as pictures), formulas, code and lists in their original structure. " +
            "Keep clear standalone section and subsection headings on their own line and format them in Markdown bold (**heading**); keep a blank line before the following paragraph. Preserve any existing bold/italic emphasis. " +
            "Preserve numbers, units, formulas, acronyms. " +
            "Never output words that live inside a picture or table (axis labels, part names, cells joined with \"|\" or commas, scale values); the reader sees the picture itself. " +
            "A sentence interrupted by a figure, table, caption, footnote or page header is one sentence: translate it completely and never end it with \"...\" unless the source does. " +
            "A numbered heading (like 11.6.2) stands alone on its own line and its text starts in a new paragraph. " +
            (if (s.targetLanguage == "fa") "Write fluent, natural, idiomatic Iranian Persian (not word-for-word), with consistent technical terms, half-space (ZWNJ) in words like می‌شود and کتاب‌ها, Persian punctuation (، ؛ ؟), and keep Latin acronyms and tags unchanged. " else "") +
            "Output ONLY the numbered blocks, nothing else before or after.${harakatRule(s)}${hint(s)}\n\nSEGMENTS:\n$body"
        return AiRequest(prompt = prompt, task = AiTask.TRANSLATE)
    }

    /** Section titles of the handout, in the handout language (Persian or English). */
    class HandoutLabels(
        val core: String, val body: String, val terms: String, val questions: String, val answers: String,
    )

    fun handoutLabels(s: ReadingSettings): HandoutLabels {
        val fa = s.handoutLanguage.ifBlank { s.targetLanguage }.ifBlank { "fa" } == "fa"
        return if (fa) HandoutLabels("چکیده", "مطالب اصلی", "اصطلاحات کلیدی", "سؤالات مرور", "پاسخ سؤالات مرور")
        else HandoutLabels("Overview", "Main content", "Key terms", "Review questions", "Answers")
    }

    private fun handoutTarget(s: ReadingSettings): String =
        Languages.byCode(s.handoutLanguage.ifBlank { s.targetLanguage }.ifBlank { "fa" }).english

    /**
     * One part of the handout. The pages are covered IN ORDER and the wording is compressed, not the content,
     * so the handout can replace re-reading the pages. Terms and questions are produced separately (buildHandoutExtras).
     */
    fun buildHandoutChunk(
        s: ReadingSettings, from: Int, to: Int, chunkFrom: Int, chunkTo: Int, text: String, index: Int, total: Int,
    ): AiRequest {
        val tgt = handoutTarget(s)
        val size = when (s.handoutDetail) {
            "compact" -> "about 25-30% of the source length: every topic is present, each in a few tight bullets."
            "full" -> "about 60-70% of the source length: nearly everything is kept, including examples (one line each)."
            else -> "about 40-50% of the source length: every topic is present with its definitions, rules, numbers and reasons."
        }
        val partNote = if (total > 1)
            "This is part ${index + 1} of $total of the handout (pages ${from + 1}-${to + 1} overall). " +
                "Continue naturally; do not write an introduction or a conclusion for this part."
        else "Do not write an introduction or a conclusion."
        val prompt = """
            You are writing a STUDY HANDOUT for a student who will study from it instead of re-reading the book.
            Source: pages ${chunkFrom + 1}-${chunkTo + 1}. $partNote

            Goal: COVER EVERYTHING THAT IS TAUGHT. Compress the wording, not the content.
            - Follow the order of the pages. Use ### headings that follow the book's own sections and topics (translate them).
            - Under each heading explain the ideas in short, clear sentences or bullets. Keep EVERY definition, rule, criterion,
              step of a procedure, formula, number, limit and unit, classification, comparison, cause and consequence.
            - An example is kept as one line stating what it shows.
            - TABLES (critical): the app cuts every numbered table out of the book as a picture. NEVER write a table in Markdown and never copy its rows.
              Where the source refers to or uses a numbered table (Table 8.1, جدول ۸.۱), END the sentence with the reference in parentheses, e.g. «... (جدول 8.1).»
              and directly after that paragraph put a line that contains ONLY [[table: 8.1]]. Use the exact number printed in the source, each number once;
              if the number is unclear, do not invent one. A section title (for example 5.4.8 Provision for the Future) is NEVER a table.
            - FIGURES: when the source discusses a numbered figure (Figure 3.2, Fig. 6.52, شکل ۵.۱۶, …) that teaches something:
              1) Whenever a sentence or bullet explains something the source illustrates with a figure, END that sentence
                 with the reference in parentheses, e.g. «... (شکل 5.27).» / "... (Figure 5.27)." Never write the reference
                 alone on its own line and never drop the figure number.
              2) Directly after that paragraph or bullet, put a line that contains ONLY [[figure: 5.27]] so the original picture is inserted.
              Use the exact number from the TEXT, each number once. Never mark a figure that no sentence of yours refers to;
              never invent a number.
            - Put key terms in **bold**; on first use add the English term in parentheses.
            - Skip only: running headers/footers, page numbers, publisher or copyright text, repeated explanations, anecdotes.
            - Do not invent facts. Stay within the source text.
            - Do NOT write a glossary, review questions or answers: they are produced separately.
            - Do not use horizontal rules (---) and no LaTeX.
            ${if (tgt.equals("Persian", ignoreCase = true) || tgt.equals("Farsi", ignoreCase = true) || tgt == "فارسی") """
            PERSIAN RTL + MIXED ENGLISH (MANDATORY):
            - Every Persian paragraph, bullet, numbered item, table cell and heading is a RIGHT-TO-LEFT Persian text unit.
            - Start Persian headings and paragraphs with Persian words, not an English acronym or Latin label.
            - Keep English acronyms, tags and technical terms in their correct natural LEFT-TO-RIGHT spelling (e.g. IFR, P&ID, NPSH, PSV, T-1200); never reverse their letters or move them to the start/left as a separate paragraph.
            - Keep an English term inline next to its Persian explanation, preferably in parentheses after the Persian term: «نقشه ابزار دقیق (P&ID)».
            - Do not put a Persian explanation on a separate line after an English acronym. Do not create standalone English-only lines unless the source itself is an English heading.
            - In mixed sentences, preserve normal Persian word order and punctuation; English tokens remain intact as inline LTR runs.
            - Keep each bullet/number and its Persian explanation in the same paragraph. Do not reorder the sentence to accommodate English words.
            """.trimIndent() else ""}

            Length: $size
            Write in $tgt as Markdown. Output ONLY the Markdown.${hint(s)}

            TEXT:
            $text
        """.trimIndent()
        return AiRequest(prompt = prompt, task = AiTask.SUMMARIZE, maxOutputTokens = 8192)
    }

    /** Overview, key terms and review questions, built from the finished notes (not from the book pages). */
    fun buildHandoutExtras(s: ReadingSettings, from: Int, to: Int, notes: String): AiRequest {
        val tgt = handoutTarget(s)
        val terms: Int
        val questions: Int
        when (s.handoutDetail) {
            "compact" -> { terms = 8; questions = 4 }
            "full" -> { terms = 18; questions = 8 }
            else -> { terms = 12; questions = 6 }
        }
        val prompt = """
            Below are study notes for pages ${from + 1}-${to + 1} of a book. Write four short parts in $tgt, in this order,
            separated by a line that contains only =====

            PART 1: a 3-5 sentence overview: what these pages are about and why it matters.
            PART 2: up to $terms key terms, one per line: - **term** (English on first use): short, clear meaning. Real technical terms only.
            PART 3: exactly $questions numbered review questions that check the most important points (a mix of recall and understanding).
            PART 4: short answers, same numbering, based only on the notes.

            ${if (tgt.equals("Persian", ignoreCase = true)) """
            PERSIAN RTL + MIXED ENGLISH (MANDATORY):
            - Write every Persian overview, term explanation, question and answer as a right-to-left Persian paragraph.
            - Start each Persian line with Persian words. Keep Latin acronyms and tags (IFR, P&ID, NPSH, PSV, T-1200) in their correct left-to-right spelling, inline with the Persian explanation.
            - Prefer «توضیح فارسی (IFR)» rather than a standalone English acronym line followed by a Persian explanation.
            - Never reverse Latin letters, move an English token to a separate left-aligned line, or change the Persian word order to accommodate it.
            """.trimIndent() else ""}
            Output ONLY the four parts and the ===== lines: no headings, no other text.${hint(s)}

            NOTES:
            $notes
        """.trimIndent()
        return AiRequest(prompt = prompt, task = AiTask.SUMMARIZE, maxOutputTokens = 4096)
    }

    /** Overview + body + terms + questions. If the extras reply cannot be split, it is appended as it is. */
    fun assembleHandout(s: ReadingSettings, body: String, extras: String?): String {
        val l = handoutLabels(s)
        val parts = extras?.split(Regex("(?m)^\\s*=====\\s*$"))?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val sb = StringBuilder()
        if (parts.size >= 4) {
            sb.append("## ").append(l.core).append("\n").append(parts[0]).append("\n\n")
            sb.append("## ").append(l.body).append("\n").append(body).append("\n\n")
            sb.append("## ").append(l.terms).append("\n").append(parts[1]).append("\n\n")
            sb.append("## ").append(l.questions).append("\n").append(parts[2]).append("\n\n")
            sb.append("## ").append(l.answers).append("\n").append(parts[3])
        } else {
            sb.append("## ").append(l.body).append("\n").append(body)
            if (!extras.isNullOrBlank()) sb.append("\n\n").append(extras.trim())
        }
        return sb.toString()
    }

    fun buildChat(s: ReadingSettings, page: Int, pageText: String, history: String, question: String): AiRequest {
        val tgt = tgtName(s)
        val system = "You are a concise study assistant in a PDF reader. Answer questions about the provided page text first, then general knowledge if needed. Reply in language of question or $tgt. Keep answers clear and succinct." + hint(s)
        val ctx = if (pageText.isBlank()) "(Page has no body text)" else pageText
        val prompt = "PAGE ${page + 1} TEXT:\n$ctx\n\n" +
            (if (history.isBlank()) "" else "HISTORY:\n$history\n\n") +
            "QUESTION: $question"
        return AiRequest(prompt = prompt, system = system, task = AiTask.EXPLAIN, maxOutputTokens = 1024)
    }
}

val RTL_LANGS = setOf("fa", "ar")