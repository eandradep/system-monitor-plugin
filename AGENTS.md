# Repository Guidelines

## Project Structure & Module Organization

This repository contains a Kotlin plugin for IntelliJ-based IDEs. Production code lives in `src/main/kotlin/dev/eandrade/sysmonitor/`; `MonitorWidgetFactory.kt` implements the status-bar widget and `SystemStats.kt` gathers system metrics. Plugin metadata and UI registration are in `src/main/resources/META-INF/plugin.xml`. Gradle configuration is in `build.gradle.kts`, with the wrapper at `./gradlew`. Unit tests live under `src/test/kotlin/` and mirror the production package structure.

## Build, Test, and Development Commands

- `./gradlew build` compiles the plugin and runs available checks.
- `./gradlew test` runs the project’s automated tests.
- `./gradlew runIde` launches a sandbox IDE with the plugin for manual verification.
- `./gradlew buildPlugin` packages an installable ZIP under `build/distributions/`.

Use the Gradle wrapper rather than a separately installed Gradle version.

## Coding Style & Naming Conventions

Follow Kotlin conventions and the surrounding code: four-space indentation, `UpperCamelCase` for classes and objects, and `lowerCamelCase` for functions and properties. Keep package names lowercase under `dev.eandrade.sysmonitor`. Use descriptive names for metric values and UI components. Keep platform-specific integration in the widget layer and system metric collection in `SystemStats.kt`; avoid adding dependencies when the JDK or IntelliJ Platform APIs suffice.

## Testing Guidelines

Add focused tests under `src/test/kotlin/` using matching package paths and descriptive `*Test.kt` names. Cover metric parsing and calculations separately from IDE UI integration where practical. Run `./gradlew test` after changes; use `./gradlew runIde` to verify widget registration and behavior in the IDE sandbox.

## Commit & Pull Request Guidelines

The repository has no Git commits yet, so no established commit format can be inferred. Write concise, imperative commit subjects (for example, `Add GPU temperature gauge`). Pull requests should explain the user-visible change, list verification commands and results, link related issues when applicable, and include screenshots for visible widget changes.

## Configuration Notes

The project targets JDK 21 and IntelliJ Platform 2025.2 (minimum build 252). Do not commit generated `build/` outputs or local IDE configuration; keep changes focused on source, resources, and Gradle configuration.
