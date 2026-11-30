# 0001 — Three modules with strict VM → use case → repository layering

**Status**: Accepted (2026-11-26). Amended 2026-11-30: repository bindings live in `:data`'s `DataModule` (decided in the H phase); the diagram, the dependency notes and the ViewModel shape now match the code.

## Context

The app has two screens, a local database that is the single source of truth, and a background sync against three PokéAPI endpoints. Most logic is in the data layer (sync, retries, persistence); the domain rules are small (group by type, sort, the Gen-1 scope rule). Code is written largely by AI agents, so a single, uniform rule about who may call what is worth more than flexibility.

## Decision

| Module | Kind | Contents |
| --- | --- | --- |
| `:app` | Android app | Compose UI, ViewModels, Navigation, Hilt modules (including `@Provides` for use cases) |
| `:domain` | kotlin-jvm | Models, repository interfaces, use cases, `PokemonScope`; depends only on Kotlin first-party libraries |
| `:data` | Android library | Room, Retrofit/OkHttp, DTOs, entities, mappers, repository implementations, sync, interceptor, and the Hilt module (`DataModule`) that binds them |

```mermaid
flowchart LR
  subgraph app[":app"]
    UI["Activity / Compose UI"] --> VM["ViewModel"]
    AppDI["UseCaseModule"]
  end
  subgraph domain[":domain"]
    UC["Use case"] --> RI["Repository interface"]
  end
  subgraph data[":data"]
    RIMPL["Repository impl / sync"] --> DB[("Room")]
    RIMPL --> NET["Retrofit / OkHttp"]
    DataDI["DataModule"]
  end
  VM --> UC
  AppDI -. provides .-> UC
  RIMPL -. implements .-> RI
  DataDI -. "binds impl to interface" .-> RIMPL
  app -. "Gradle dependency only, so Hilt can collect DataModule" .-> data
```

- Dependency direction: `:app → :domain ← :data`. `:app` also depends on `:data`, only so Hilt can collect `DataModule`. Repository bindings live in `:data`; `:app`'s Hilt modules provide use cases and import no `:data` type. The rule is that only Hilt modules may import `:data`, and today none does.
- Call path has no exceptions: Android component → ViewModel → use case → repository. The Activity-level sync trigger goes through an Activity-scoped `MainViewModel`.
- Use cases have no `@Inject`; they are provided with `@Provides`, keeping `:domain` free of DI annotations.
- Naming: `XxxDto` (`data.remote.dto`), `XxxEntity` (`data.local.entity`), `Xxx` (`domain.model`).
- `HomeViewModel` follows a light MVI shape: one `StateFlow<HomeUiState>` out, one `onIntent(HomeIntent)` in. `DetailViewModel` only exposes state, and the Activity-scoped `MainViewModel` has two plain trigger functions and no state. No MVI framework, no separate reducer.

## Alternatives considered

- **Single module**: fastest to set up, but nothing stops UI code from reaching into Room or Retrofit.
- **VM may call repositories directly for reads**: fewer pass-through use cases, but the rule becomes "it depends", which agents apply inconsistently.
- **Activity injects `RequestSync` directly**: one class fewer, but it is the one exception to the call path.
- **Reuse `HomeViewModel` from the Activity**: it is scoped to the home back-stack entry, so `by viewModels()` in the Activity would create a second instance.
- **MVI framework (Orbit, Mavericks)**: an extra dependency for two screens.

## Consequences

- Most use cases are one-line pass-throughs; the only real domain logic is `groupByType`. Accepted as the price of a single rule.
- The `:app → :data` dependency carries no imports today. Nothing in the build enforces that, so it is kept by review.
