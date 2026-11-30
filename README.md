# Pokédex

[繁體中文](README.zh-TW.md)

An offline-first Pokédex for the first 151 Pokémon. Data is fetched from [PokéAPI](https://pokeapi.co/), stored in Room, and shown as it arrives. You can capture Pokémon into a pocket and release them, and the "Evolves from" link (bonus) opens the pre-evolution's detail screen.

<img src="docs/screenshot.png" alt="Home screen: My Pocket with three captured Pokémon above the type rows" width="320">

**Start with [NOTES.md](NOTES.md)**: trade-offs, what was cut, and how AI was used.

## Build and run

Requirements: JDK 17+, Android SDK (compileSdk 37, minSdk 26). Android Studio with AGP 9.3 support, or the Gradle wrapper (Gradle 9.5).

```sh
./gradlew assembleDebug                        # build
./gradlew installDebug                         # install on a running emulator or device
./gradlew test                                 # JVM tests, all modules
./gradlew :data:connectedDebugAndroidTest      # Room instrumented tests (start an emulator first)
```

## Modules

```mermaid
graph LR
  app[":app<br/>Compose UI, ViewModels, Hilt wiring"] --> domain[":domain<br/>models, repository interfaces, use cases"]
  data[":data<br/>Room, Retrofit/OkHttp, sync"] --> domain
  app -. "Hilt modules only" .-> data
```

- `:domain` is pure Kotlin with no Android dependency.
- Android components → ViewModel → use case → repository, with no exceptions. Only `:app`'s Hilt modules may import `:data`.
- Sync decides what to fetch only from what is missing in the database, so an interrupted run resumes where it stopped.

## Documents

| Document | What it is |
| --- | --- |
| [NOTES.md](NOTES.md) | Answers to the six questions in the assignment |
| [docs/design/](docs/design/README.md) | ADRs: each decision, the alternatives considered, and the consequences |
| [docs/spec.md](docs/spec.md) | Implementation spec, frozen interface contracts, and the test list (Traditional Chinese) |
| [docs/devlog.md](docs/devlog.md) | Development log: timings, what the AI produced, what review caught, what the human changed (Traditional Chinese) |

## Known limitations

See [NOTES.md](NOTES.md), questions 4 and 5.
