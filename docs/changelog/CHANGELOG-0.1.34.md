# MindPage 0.1.34

## Geometry-aware read-aloud content selection
- Added a PDF text-layer speech extraction path based on PDFium character bounding boxes.
- Reuses positioned characters to build words, lines and paragraph blocks; no additional OCR engine or network service is required for PDFs with a usable text layer.
- Filters compact, isolated labels near Figure/Table captions while preserving captions, numbered headings and list items.
- Uses the filtered source text for original and translated read-aloud plans. Existing page translations are reused only when their stored source exactly matches the filtered text, preventing old cached translations from bringing diagram labels back.
- Falls back to the existing extraction/OCR path when the PDF has no text layer or the character geometry is incomplete.
- Bumped Android versionCode to 34 and versionName to 0.1.34.

## Validation
- Source-level checks completed.
- Gradle compilation could not be run because this environment could not reach services.gradle.org to download Gradle 8.9.
