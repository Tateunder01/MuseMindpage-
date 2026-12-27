# MindPage 0.1.71

## Handout structure and table handling
- Tightened the study-handout prompt so numbered section headings and captions cannot be mistaken for tables.
- Text-based tables must be emitted as Markdown with their original rows, columns, and empty cells.
- Table image crops are no longer auto-inserted from captions alone; only explicit model markers may request a genuinely visual/schematic table.
- If a Markdown table and a table image marker are emitted for the same nearby content, the Markdown table takes precedence to prevent duplication.
- Fixed Markdown table parsing so empty interior cells are preserved and separator rows are ignored.
- Added regression tests for table parsing and handout table-vs-heading instructions.
