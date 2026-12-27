# MindPage 0.1.69

- Tables in handouts: text-only tables are rebuilt as translated Markdown tables. Tables that contain drawings/schematics (P&ID sketches, equipment symbols, …) still use a crop from the book via `[[table: N]]`.
- Figures: markers the model omitted are filled in from the page captions when the prose (or the page itself) names them, so important figures like 5.17 are no longer silently dropped. In-text references such as “(Figure 5.27)” / «شکل 5.27» are kept in the prose; a second copy is not appended when the number is already there.
- Figure crops: more generous top/bottom margin, softer ink threshold so pale frame lines survive, slightly higher JPEG quality. Side-by-side cuts are unchanged.
- Range translation: same hybrid table rule (Markdown when the page was rebuilt as a table; otherwise a book crop for schematic / missed tables). Figure references in the body are preserved by the translation prompt.
- Background banner: while a handout or translation runs, only a small non-intrusive chip (“در حال تولید جزوه…” / “در حال ترجمه…”) is shown. The full success/error card appears only when the job finishes.

Not verified here: the project could not be compiled in the authoring environment (no Gradle/Kotlin). Brackets were checked; the GitHub Actions build is the real compile test.
