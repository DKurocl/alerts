# Baseline gallery

- A1, 2026-12-07. Render the alerts-v72 production tree with explicit manual, offline, denied-access, timetable and widget theme cases. Known gaps: CI images pending and the System UI tile is outside the Robolectric gallery.
- A1 review. Inspected v72 light and dark renders and documented nine surface findings. Known gaps: System UI tile screenshot and extended fixture run pending.
- A2, 2026-12-07. The expanded v72 CI gallery is green at run 47861575442. Committed the new screen layouts and SPEC locally in 5ee4a32 after kit sync 535ca3d and audit 1faec0f. Known gaps: full skill export from the private kit to this public repository awaits an owner decision; this branch keeps v72 production source.
- A3, 2026-12-07. Local implementation 0ba6c66 adopts family navigation and editor sheets. An API 37 emulator preserved the typed draft, editor and scrolled row in both directions; 48 encoded frames per change. System UI tiles captured for v72 and the restyle. Known gaps: production source export pending.
- A4, 2026-12-07. Added 61 before/after sheets and light and dark overviews in docs/restyle/gallery. Images compare v72 CI 47861575442 with restyle 72a69a8 (local Robolectric and API 37 System UI). Complete source and checks are in private kit branch ci/alerts-restyle-v72. Known gaps: integration CI and battery measurement pending; no owner-signed release.
