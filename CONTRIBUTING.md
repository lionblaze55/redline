# Contributing to Redline

Thanks for helping. Bug reports, adapter and car reports, documentation fixes and code are all welcome.

## Reporting problems

Use the [issue forms](https://github.com/lionblaze55/redline/issues/new/choose). For anything connection-related, attach the adapter log: More › Adapter console, turn on **Log all adapter traffic**, reproduce the problem, then **Share log**. The log shows exactly what the adapter and car said, which is usually enough to find the cause.

Reports of adapters and cars that *work* are useful too; use the "Adapter or car report" form.

## Working on the code

Start with the [Developer guide](docs/wiki/Developer-Guide.md): how to set up, where to change what, and a first change step by step. The other pages, all in [`docs/wiki/`](docs/wiki/):

- [Architecture](docs/wiki/Architecture.md): how the app is put together, and a table of which file holds what.
- [Code tour](docs/wiki/Code-Tour.md): one reading from the car to a gauge.
- [Building and testing](docs/wiki/Building-and-Testing.md): build, tests, screenshots, CI.
- [Code recipes](docs/wiki/Code-Recipes.md): step-by-step guides for common changes, such as adding a PID, a setting or a transport.
- [Debugging](docs/wiki/Debugging.md): reading an adapter log, and reproducing faults without a car.
- [Protocol notes](docs/wiki/Protocol-Notes.md): ELM327 commands, adapter quirks, ISO-TP and UDS.

### Ground rules

- **`core/` stays free of UI code**, and apart from the Android transports, free of Android APIs. That's what keeps the OBD stack testable on the JVM.
- **Anything that talks to the car gets a simulator-backed test.** Teach `DemoTransport` to answer the new request, then test through `ObdSession`. A parser fix starts with the raw adapter output added to `ParserTest`.
- **Never rename a value key** (`01.0C`, `calc.boost`...). Saved dashboards, alerts and logs refer to them.
- **New settings and saved fields need defaults**, and readers must fall back to them, so updates never break existing installs.
- **Keep values in metric units** internally. Convert only for display, in `UnitFormatter`.
- **Don't add third-party PID lists or DBC files** to the repository. Users import their own; this keeps licensing simple.
- **User-facing text** is plain and specific. Error messages say what to check, not just what failed. Gauge labels are words, not abbreviations.
- **One job per file.** A new screen or helper gets its own file with a comment at the top saying what it is for. Logic that doesn't need the connection (a filter, a plan, a formula) goes in a small class of its own under `core/`, where it can be unit-tested directly.

### Before opening a pull request

```
./gradlew :app:testDebugUnitTest
python3 tools/check_code.py
python3 tools/check_docs.py
```

Update the relevant wiki page in `docs/wiki/`, and add a line to `CHANGELOG.md` under *Unreleased*. If you changed PIDs or calculated values, regenerate the sensor reference with `python3 tools/gen_sensor_reference.py`.

Keep pull requests focused: one fix or feature each is much easier to review.

### Code style

Follow the existing style; `.editorconfig` sets the basics. In short: Kotlin official style, 4-space indents, trailing commas, a comment above every class and function other files can use (`tools/check_code.py` checks). Comments explain *why* (a protocol rule, an adapter quirk), not what the next line does.

## Releases

Maintainers release by bumping `versionName` in `app/build.gradle.kts`; see [Releasing](docs/wiki/Releasing.md).

## Licence

By contributing, you agree that your contributions are licensed under the [GPL-3.0](LICENSE), like the rest of the project.
