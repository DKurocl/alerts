# Daily brief

The brief lives below the home civil status. Its heading stays in place when the lines give way to text. The whole summary is the expansion target. Details, charging and a question shortcut remain in the Now scroll. Ask Alerts and On-device AI use the existing page host and Back path.

## Calibration

A supplied 572 x 1280 Pixel screen recording shows Battery usage at 5 to 8 seconds and Weather at 13 to 15 and 17 to 19 seconds. The recording is private and is excluded from the project. The Weather card is the geometry reference. The recording does not include a tap on the chevron.

| Measurement | Reference | Compose |
| --- | --- | --- |
| Left edge of the lines at 572 px width | 46 px | 46 px |
| Long and short widths | 480 px and 288 px | 480 px and 288 px |
| Peak travel | Rightward, about one width per second | Rightward, 1000 ms linear repeat |
| Lower line | Same speed, crest one third of a width to the left | Same wavelength with a 1/3 phase shift |
| Ready state | Text and chevron appear together | Single state change, no crossfade |
| User expansion | Not observed | Family expansion motion |

Reference frames were sampled from both Weather loads. The top red channel varied from about 164 to 210. The colours in the dark theme are an adaptation. The horizontal shift comes from fitting the first harmonic of each stripe across several frames. The waveform repeats seamlessly. The shorter stripe shows part of the same wavelength. Scaling a complete gradient into the shorter stripe would change its speed.

The test viewport is 448 x 1000 dp at 2x density. The comparison normalizes the width to 572 px and aligns the top of each card. This is a calibration choice. Device density, font rendering and animation scale are unspecified. Heights depend on text wrapping. The icon uses the family symbols.

The video shows variable latency. The sample intervals with fully coloured lines last about 1.7 to 1.8 seconds. Alerts uses one second for a new day or queue, then shows the local summary even if inference is still pending. A first storage read can take longer. Tapping skips the reveal. The saved tab remembers a topic and reveal key. Displayed times and durations always come from current local data.

## Reproduction

Run the app unit tests with Android resources, then run the motion gate with NumPy and Pillow installed.

```sh
./gradlew :app:testDebugUnitTest :family:testDebugUnitTest -Pheavy=true
python3 scripts/check_brief_film.py
python3 scripts/check_alerts_films.py
```

GalleryTest captures 80 Compose frames in each theme at 32 ms intervals under `apps/alerts/build/reports/brief-film`. The scan checks the stripe geometry, direction, speed and phase before the content swap. The captures use a controlled clock. They cannot measure physical frame pacing.

## On-device validation

On the target phone, test the first open, home and resume, tab return, day change, rotation, an outage plan revision, power saver and Remove animations. Verify TalkBack reads the civil status first, the loading label once, then the summary and its expansion state. Check the model availability and explicit download path after opting in. Compare the same question with the model disabled and with a model available. A change of topic must never replace the underlying timetable, power source or civil alert.

The [ML Kit Prompt API](https://developers.google.com/ml-kit/genai/prompt/android/get-started) is used for selection only. The [GenAI terms](https://developers.google.com/ml-kit/genai-terms) cover adult use and Google metrics. No model string is rendered as a time, place, notification or safety instruction.
