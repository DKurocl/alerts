# Source fixtures

See [source research](../docs/SOURCES.md) for provenance and capture status. All samples were recorded or collected from provider documentation on 2026-11-30.

| Fixture | Provenance |
|---|---|
| `alerts-in-ua/iot-v1-unauthorized.json` | Actual public IoT endpoint response, HTTP 401. |
| `alerts-in-ua/iot-v1-docs-example.json`, `alerts-in-ua/iot-v2-docs-example.json` | Provider documentation's JSON strings, not live captures. |
| `hoe/schedule-2026-11-30.html` | Relevant date and queue paragraphs from the public schedule page, with unrelated markup removed. |
| `hoe/forecast-update-2026-11-27.html` | Relevant date, revision and queue paragraphs from the provider's update article, with unrelated markup removed. |
| `hoe/settlements-khmelnytskyi.json` | Actual city-autocomplete response, HTTP 200. |
| `hoe/streets-khmelnytskyi.json` | Actual public street-autocomplete response, HTTP 200. |
| `alerts-in-ua/active-upstream-excerpt.json` | Selected records and fields from the [MIT-licensed provider SDK fixture](https://github.com/alerts-ua/alerts-in-ua-py/blob/fc46a14c8270bdbd2d932ea3ab99eb436a4bd228/tests/fixtures/active_alerts.json), trimmed upstream from a live active-alert response. |
| `alerts-in-ua/active-synthetic-detail.json` | Synthetic, written on 2026-12-10 from the field list in the provider documentation (devs.alerts.in.ua) to exercise alert kinds, hromadas, threats, a finished threat and unknown types. Not a live capture. |
