# Contributing

Thanks for helping. Bug reports, ideas and pull requests are all welcome.

## Before you start

- For anything bigger than a small fix, open an issue first so we agree on the goal.
- Plans and design notes live in [`docs/plans/`](docs/plans/).

## Build and test

You need JDK 17 or newer to run Gradle, and Node.js to build the VS Code extension.

```
./gradlew :core:test     # core tests (Windows: gradlew.bat :core:test)
./gradlew build          # everything: all jars and the server
```

Jars end up in `core/build/libs/` and `server/build/libs/`. The VS Code extension is packaged with `scripts/package-vscode.ps1`.

## Rules

- **Java 8 source level.** Everything under `core/src/main` must compile with `--release 8`: no `var`, records, text blocks, `List.of`, `String.isBlank` and so on. The same sources are also compiled for Java 17.
- **No vendor material.** No product names, jars or data from any host application. Hosts are described only as "hosts that embed Jython".
- **Positions** are 0-based line and column in UTF-16 code units in the library. The CLI prints them 1-based.
- **CLI tunables are flags** with defaults, not environment variables.
- **Tests** accompany behaviour changes. Run `./gradlew :core:test` before you push.
- **Changelog.** Every user-visible change adds an entry under `## [Unreleased]` in [`CHANGELOG.md`](CHANGELOG.md) (Added / Changed / Fixed / Removed), in the same commit.

## Pull request flow

1. Fork the repo (or branch, if you have access) and name the branch `<issue-number>-<short-slug>`.
2. Make your change with tests and a changelog entry.
3. Push and open a pull request. Say what changed and why, and write `Closes #<issue>` (or `Refs #<issue>`) in the description.
4. CI (`Build`) must pass. A maintainer reviews and merges.

## Security

Do not report vulnerabilities in public issues. See [SECURITY.md](SECURITY.md).

## License

By contributing you agree that your work is licensed under Apache-2.0, like the rest of the project.
