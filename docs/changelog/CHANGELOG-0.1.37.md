# MindPage 0.1.37

## First-run introduction and permanent API-key help
- Added a short, next/back first-run introduction focused on the reader's actual tools.
- Added a persistent, five-step Google AI Studio API-key guide in Settings, including project creation, key copying, and adding/testing the key in MindPage.
- Added an Iran-specific VPN reminder for AI features without attempting to infer the user's country.

## Translation structure
- Translation extraction now prefers the geometry-structured PDF text path consistently.
- Added translation-only cleanup that removes standalone folio numbers and publisher boilerplate while preserving line breaks.
- Larger standalone PDF title lines are marked as Markdown bold; AI translation is explicitly instructed to keep headings bold and separate from following paragraphs.
- Google translation now preserves Markdown emphasis markers and no longer flattens heading/paragraph line breaks before translation.
- The result renderer now combines wrapped lines into paragraphs while keeping headings, lists, and tables as distinct blocks.

## Reading and highlight
- Reduced radial tools-menu opening latency by removing per-item coroutine delays and bouncy spring animations in favor of short tweens.
- Tightened geometric filtering of running headers and footers for read-aloud and structured translation.
- Fixed a broken fuzzy sentence-matching fallback: token matching now receives the original sentence, rather than an already space-stripped string. This improves highlight-to-text matching when PDF extraction normalizes or drops characters.
- Read-aloud fallback text now removes high-confidence standalone page furniture before speech preparation.

## Validation
- Source and archive structure checks completed.
- A full Android Gradle build could not be run in this environment because Gradle 8.9 is not cached and `services.gradle.org` is unreachable. Build validation is therefore still required in CI or on a machine with the Gradle distribution available.
