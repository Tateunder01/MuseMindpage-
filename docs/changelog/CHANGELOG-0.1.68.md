# MindPage 0.1.68

- Handout tables: the model is now told to rebuild every important table as a compact Markdown table (translated headers/cells, numbers kept). `[[table: …]]` markers are no longer requested, so tables are no longer replaced by cropped images from the book. Figures still use `[[figure: X]]` and are cut out of the page as before.
- Range translation: table captions no longer trigger a book crop. Only figures are inserted as images; tables rely on the translation prompt that already rebuilds them as Markdown tables.
- Background job banner: the “در حال ترجمه / در حال تولید جزوه” progress card is hidden while the job runs so it no longer covers the reader. The bottom banner appears only when the job finishes successfully (with Open) or fails (with the error message), and can still be dismissed.

Not verified here: the project could not be compiled in the authoring environment (no Gradle/Kotlin). Brackets were checked; the GitHub Actions build is the real compile test.
