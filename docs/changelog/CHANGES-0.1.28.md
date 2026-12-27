# MindPage 0.1.28 — handout (جزوه) rewrite

Why handouts were short (10 pages -> 2-3 pages)
- The prompt asked for 20-30% of the source and "do NOT walk through the pages"; big ranges were then re-ranked and cut again by a final MERGE call. About half of what remained was key terms and questions.

What changed
- Pages are summarized in order in groups of about 3 pages (max ~8000 chars); the parts are JOINED, there is no second merge pass.
- Each part must keep every definition, rule, step, number, formula and classification; examples become one line; tables are kept.
- Size chips: Compact ~30%, Balanced ~50% (default), Full ~70%.
- Overview, key terms (8/12/18) and review questions (4/6/8) are built in one small extra call from the finished notes and put around the body: Overview -> Main content -> Key terms -> Questions -> Answers. If that call fails the handout is still delivered.
- Every finished part is cached, so retry after an error only repeats the missing parts. Handout cache key v8.
- Version 0.1.28 (code 28).
