# jython-ls agent instructions

Jython 2.7 language tooling: a reusable core library, a CLI linter, later a language server.

## Rules

- **Java 8 source level.** Everything under `core/src/main` must compile with `--release 8`: no `var`, records, text blocks, `List.of`, `String.isBlank`, etc. The same sources are also compiled for the modern target (`modernRelease` in `gradle.properties`).
- **No vendor material.** No product names, jars or data from any host application in the repo. Hosts are described only as "hosts that embed Jython".
- Positions are 0-based line and column in UTF-16 code units.
- CLI tunables are flags with defaults, never environment variables.
- Every user-visible change gets a `CHANGELOG.md` entry once releases exist.
- License is Apache-2.0. Root package is `jythonls`.

## Commands

- Test: `./gradlew :core:test` (Windows: `gradlew.bat :core:test`)
- Full build, all three jars: `./gradlew build`

## Plans

Specs and plans live in `docs/plans/`. Current: `2026-12-01-m1-linter-plan.md`.
