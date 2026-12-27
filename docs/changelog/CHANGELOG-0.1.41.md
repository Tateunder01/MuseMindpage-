# MindPage 0.1.41

- Made Gemini audio cleanup more conservative at clip endings: require a real quiet gap before trimming even loud noisy bursts, preserve a wider safety margin, retain longer attached final sibilants, and shorten the fade-out to avoid dulling the last syllable.
- Strengthened the page-level translation instructions to preserve the source page's block order, paragraph boundaries, numbered section headings, bold title hierarchy, list nesting, equations, and table structure. Figure captions and diagram-only labels remain excluded from the requested main-text translation.
- Bumped translation cache versions so results generated under the older formatting instructions are not silently reused.
- Expanded the first-run tour and API-key setup guide with clearer step-by-step instructions and common error explanations.
- Audited Persian UI direction: the app root already switches to RTL for Persian; onboarding and the API-key guide now explicitly use right-aligned Persian copy while keeping Google/API examples LTR.
