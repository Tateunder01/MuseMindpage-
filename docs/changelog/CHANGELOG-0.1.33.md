# MindPage 0.1.33

## Reader interaction fixes
- Reworked the text-selection toolbar into a two-tier, Boox-inspired layout: selection styles and color palette above a compact icon toolbar.
- Increased the selection loupe's source resolution and tightened its crop substantially so the text beneath the selection point is visibly magnified instead of appearing nearly unchanged.
- Kept the PDF reader alive when opening Settings from the reader. Back from Settings (and Usage) now returns to the same open document and reading position rather than closing the PDF and returning to the library.
- Bumped Android versionCode to 33 and versionName to 0.1.33.

## Build note
- Source archive validation completed. A local Gradle compile could not be run in this environment because the Gradle distribution host was unreachable.
