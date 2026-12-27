# MindPage 0.1.27 — changes

AI tools (Quiz, Study Mode, Grammar, Vocab, Summary, Explain)
- These tasks used a different model order (FLASH_FIRST) than translation. They now use the same cheap-first order, so they reach the models that already work.
- A TIMEOUT is no longer retried on the same model (one hanging model could use the whole 3-minute budget).
- BAD_REQUEST (HTTP 400) no longer stops the whole request after 2 models; it stops after 4. A "User location is not supported" error stops at once with a clear VPN message.
- Study screen shows which model is running and rethrows coroutine cancellation instead of showing it as an error.
- The error text now keeps up to 160 characters of the real API message.

Landscape
- RadialSpeedDialMenu: radius is computed from button size and angle step (no overlap); flatter 170° arc in landscape, 150° in portrait.

Version 0.1.27 (code 27).
