# Contributing to Oops

Thanks for taking an interest in **Oops**! Contributions of all kinds—bug reports, discussions, documentation, and code—are welcome.

By participating in this project, you agree to follow our [Code of Conduct](CODE_OF_CONDUCT.md).

## Reporting Issues

- **Bugs**: Search existing issues first, then open one in the [issue tracker](https://github.com/Gemoed/oops/issues) with clear reproduction steps, expected vs. actual behavior, and your device/Android/app version (plus logs or screenshots if helpful).
- **Security vulnerabilities**: Please do **not** open a public issue or pull request. Use GitHub's [private vulnerability reporting](https://github.com/Gemoed/oops/security/advisories/new) instead.

## Contributing Code

- **Bug fixes** are always welcome—open or comment on an issue so we can track the fix.
- **Larger changes, refactors, or new features** require opening an issue first so we can agree on scope and design before you invest time in a pull request.

### Workflow

1. Fork the repository and create a branch from `main`.
2. Keep changes focused and minimal; avoid unrelated edits.
3. Follow the project's layered Clean Architecture boundaries:
   - Keep `:core:model` pure Kotlin/JVM.
   - Keep GeckoView strictly inside `:core:browser`.
   - Build UI in Jetpack Compose / Material 3 with proper edge-to-edge insets.
   - Include the Apache 2.0 license header on new source files.
4. Add or update unit tests for your changes.
5. Format your code and run checks locally:

   ```bash
   ./gradlew spotlessApply --no-daemon
   ./gradlew testDebugUnitTest :app:assembleDebug --no-daemon
   ```

6. Use clear, conventional commit prefixes (for example: `feat:`, `fix:`, `perf:`, `refactor:`, `docs:`, `chore:`).
7. Open a pull request against `main` explaining what changed, linking any related issue, and noting how you verified it.

## Code Formatting & Style

Oops uses **Spotless** (with **ktlint**) to enforce consistent formatting and Apache 2.0 license headers across Kotlin, Gradle, and XML files. See [STYLEGUIDE.md](STYLEGUIDE.md) for code conventions, and run `./gradlew spotlessApply --no-daemon` if formatting checks fail.

## License

No CLA is required. Under Section 5 of the [Apache License, Version 2.0](LICENSE), any contribution intentionally submitted for inclusion in Oops is licensed under those same terms unless you explicitly state otherwise.
