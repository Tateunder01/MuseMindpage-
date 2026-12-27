# MindPage 0.1.66

- Fixed handout figure insertion being silently limited to the first 14 distinct figure/table references.
- Improved side-by-side figure crop boundaries: use visual caption centres instead of PDF character extraction order, which can differ in RTL documents.
- Added a 30-second gradual fade-out for generated audio at the end of the sleep timer. System TTS audio still stops at the timer boundary.
