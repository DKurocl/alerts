# Daily brief

The brief lives on Now. The district status always comes first. The agenda takes priority during an alert, a failed reading or an event in progress. The Daily brief switch under Settings and Now controls visibility independently of model consent. Its heading stays in place when the lines give way to text. The whole summary is the expansion target. Details, charging and a question shortcut remain in the Now scroll. Ask Alerts and On-device AI use the existing page host and Back path.

## Shared controls

The family module owns FamilyBrief, FamilyAskPage, NanoSettingsPage, NanoSettingsRow and the prompt selection lifecycle. Alerts owns the eligible topics, local answers, alert exclusions and navigation. The optional FamilyNanoClient matches the pixel-apk adapter. Run the bundled scripts/check_family.py and scripts/check_design.py against this checkout before release.

## Calibration

A supplied 572 x 1280 Pixel screen recording shows Battery usage at 5 to 8 seconds and Weather at 13 to 15 and 17 to 19 seconds. The recording is private and is excluded from the project. The Weather card is the geometry reference. The recording does not include a tap on the chevron.

| Measurement | Reference | Compose |
| --- | --- | --- |
| Left edge of the lines at 572 px width | 46 px | 46 px |
| Long and short widths | 480 px and 288 px | 480 px and 288 px |
| Peak travel | Rightward, about one width per second | Rightward, 1000 ms linear repeat |
| Lower line | Same speed, crest one third of a width to the left | Same wavelength with a 1/3 phase shift |
| Ready state | Text and chevron appear together | Single state change, no crossfade |
| Agenda after the reveal | Next clock travels 33 px in about 250 ms, no reversal | The space below the ready card eases to the measured height in 250 ms |
| User expansion | Not observed | Touch only, damping ratio 0.8, stiffness 550, short fade |

Reference frames were sampled from both Weather loads. The top red channel varied from about 164 to 210. The colours in the dark theme are an adaptation. The horizontal shift comes from fitting the first harmonic of each stripe across several frames. The waveform repeats seamlessly. The shorter stripe shows part of the same wavelength. Scaling a complete gradient into the shorter stripe would change its speed.

The test viewport is 448 x 1000 dp at 2x density. The comparison normalizes the width to 572 px and aligns the top of each card. This is a calibration choice. Device density, font rendering and animation scale are unspecified. Heights depend on text wrapping. The icon uses the family symbols.

The video shows variable latency. The sample intervals with fully coloured lines last about 1.7 to 1.8 seconds. Alerts uses one second for a new day or queue, then shows the local summary even if inference is still pending. A first storage read can take longer. Tapping skips the reveal. The saved tab remembers a topic and reveal key. Displayed times and durations always come from current local data.

## Movement below the brief

In the supplied recording the chevron appears at 14.917 s and 18.667 s. Both times the text and rounded card are already complete. The clock icon below the card starts at y = 799 px and ends at y = 832 px. Its first dark pixel reaches the final position after 241 ms and 249 ms respectively. These are video observations, with rounding and variable frame intervals.

For the second reveal, sample the top of the clock in x = 50 to 73 px, starting at y = 782 px, with a luma threshold of 60. The first chevron frame is time zero. The comparison rounds timestamps to milliseconds.

| Elapsed ms | 0 | 16 | 32 | 49 | 66 | 82 | 100 | 116 | 133 | 149 | 166 | 182 | 200 | 215 | 233 | 249 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Travel px | 0 | 0 | 1 | 2 | 4 | 7 | 10 | 13 | 16 | 20 | 23 | 26 | 28 | 30 | 32 | 33 |

The cubic control points (0.31, 0) and (0.59, 1) fit both traces with a one-frame start. They are estimates. The original interpolator is unknown. Compose places the new card in full and changes the height reserved for it. Travel comes from the measured content. The 448 dp fixture needs only 2 dp. At 412 dp the third line adds a further 24 dp. When growth exceeds 26 dp, the extra space is reserved immediately to protect the next heading. A cached return starts at the measured height.

A tap uses a separate visibility transition for details. It keeps the outgoing rows while folding them, accepts a second tap during travel and has a small spring at the end. These parameters and the fade on details are design choices. The brief text and chevron have no fade. Battery Saver and Remove animations show the selected state directly, even during an expansion.

## Reproduction

Run the app unit tests with Android resources, then run the motion gate with NumPy and Pillow installed.

```sh
./gradlew :app:testDebugUnitTest :family:testDebugUnitTest -Pheavy=true
python3 scripts/check_brief_film.py
python3 scripts/check_alerts_films.py
```

GalleryTest writes two films per theme to `apps/alerts/build/reports/brief-film`. The 448 dp captures use 80 frames at 32 ms intervals for the stripe geometry, direction, speed and phase. The 412 dp captures use 160 frames at 16 ms intervals. The scan checks the last line and arrow at handoff, a fixed header, monotonic agenda travel, maximum error of 1.5 px after normalizing travel to 33 px and tap overshoot below 2.5%. The test also interrupts a collapse, reopens, then closes completely. The CSV files include the top of the agenda heading in pixels. The captures use a controlled clock. They cannot measure physical frame pacing.

## On-device validation

On the target phone, test the first open, home and resume, tab return, day change, rotation, an outage plan revision, power saver and Remove animations. Verify TalkBack reads the civil status first, the loading label once, then the summary and its expansion state. Check the model availability and explicit download path after opting in. Compare the same question with the model disabled and with a model available. A change of topic must never replace the underlying timetable, power source or civil alert.

The [ML Kit Prompt API](https://developers.google.com/ml-kit/genai/prompt/android/get-started) is used for selection only. The [GenAI terms](https://developers.google.com/ml-kit/genai-terms) cover adult use and Google metrics. No model string is rendered as a time, place, notification or safety instruction.
