# MindPage 0.1.52

- Smart Highlight is now a checked setting in the reader overflow menu; its page/document cleanup actions are grouped in an indented expandable section.
- Persian handout body, overview, glossary terms, review questions and answers now have explicit RTL and mixed Persian/English acronym formatting requirements.
- Handout PDF rendering uses an explicit RTL paragraph base direction, so a Latin acronym at the start of a Persian paragraph no longer flips the whole paragraph to left alignment.
- PDF text reconstruction now restores right-to-left word order from character geometry for Persian/Arabic lines, including table and multi-column fragments.
- Read-aloud keeps more meaningful short single-line explanations and list items instead of silently filtering them out.
