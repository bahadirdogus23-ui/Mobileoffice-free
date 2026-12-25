# Rules for contributors and coding agents

The plan is [docs/RAPOR-VE-PLAN.md](docs/RAPOR-VE-PLAN.md); decisions are recorded in [docs/adr/](docs/adr/).
User-facing text is Turkish first, English second; code, comments and commit messages are English.

## Layout

| Path | What |
|---|---|
| `rust/` | Cargo workspace. `mo-<format>` crates wrap one ArtCraft engine each (`mo-measure` is engine-free shared measuring geometry); `mo-ffi` is the only `cdylib` and the only crate that knows about UniFFI |
| `android/` | Gradle project: `:app` (Compose UI) and `:engine` (generated Kotlin bindings + `.so`) |
| `scripts/build-native.sh` | Builds `libmo_ffi.so` for Android ABIs and generates the bindings; run before Gradle |
| `tools/jvm-smoke/` | Runs the generated Kotlin bindings against the host library on a JVM |

## Invariants

1. **Internet only for the update check, no analytics, no Google Play services.** The internet is used ONLY to check
   for and download updates from the project's GitHub releases (`version.json` and the APKs of the `gelistirme`
   pre-release; HTTPS to `github.com` and its `*.githubusercontent.com` download host, nothing else). No analytics, no
   tracking, no other hosts, no personal data in requests; the person can turn the check off in Settings
   (ADR-0007). Builds for Google Play (`-Pmo.selfUpdate=false`) have no self-update and no internet permission.
   Besides that, the only permissions are storage access for listing the person's documents (ADR-0002) and those
   the update needs (install packages, network state, notifications only when the person turns them on);
   everything works without them.
2. **Engines are reached only through `mo-*` bridges, and edits only through engine commands** (`execute(id, json)`).
   Do not reimplement in Kotlin what an engine command already does.
3. **Engine calls run on one thread per document** (see `SheetViewModel.engine`). Never call an engine from the UI thread.
   The one exception is the bridge's stateless measuring arithmetic (`cadMeasure`, `cadLengthIn`, `pdfPaperSize`…: no document),
   which may run on any thread; on the UI thread only through `measuringMath` (a fallback instead of a crash).
4. **Never lose user data.** Opening never writes; saving writes the whole file with `"wt"`; anything the engine reports
   it could not keep is shown to the person.
5. **Upstream engines are pinned by commit** in `rust/Cargo.toml`. Bump them deliberately, in their own PR, with tests.
   Do not use ArtCraft names or logos anywhere in the app.
6. **Case conversions for identifiers use `Locale.ROOT`** (Turkish `i`/`İ`), never the default locale.
7. **A document never sits whole in the Java heap** (Android gives an app about 256 MB of it, and one presentation can
   be larger): files go to the engines and come back as `FileBytes`, in chunks (`WholeFile.kt`, ADR-0010).

## Change log

Every user-visible change adds an entry at the top of [docs/degisiklikler.json](docs/degisiklikler.json) in the same
commit: `{"at": "<now, date -u +%Y-%m-%dT%H:%M:%SZ>", "kind": "yeni|iyileştirme|düzeltme", "tr": "…", "en": "…"}`.
One short, plain line per language for the person using the app (formal "siz", no code names); merge related commits
into one entry, skip CI/test-only changes. The update sheet shows the entries newer than the installed build's commit
time, so `at` must not be earlier than when the change was written (ADR-0007).

## Before pushing

```sh
cd rust && cargo fmt --all --check && cargo clippy --workspace --all-targets -- -D warnings && cargo test --workspace
cargo build -p mo-ffi && ../tools/jvm-smoke/gradlew -p ../tools/jvm-smoke test
cd .. && python3 -m unittest discover -s scripts -p 'test_*.py'   # version.json and the change log
```

The Android build needs the Android SDK and NDK (see README); CI builds the APK on every push.
