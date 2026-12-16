# Apple TV Remote

This Android app controls devices on the home network. See [README.md](README.md) for supported devices, setup, and the repository layout.

## Build and verify

- Use `./gradlew :core:test` for Kotlin protocol and search tests.
- Use `./gradlew :app:testDebugUnitTest` for Android UI and app logic tests. Review `.github/workflows/build.yml` for the CI environment and tests that use live data.
- A push to `main` builds and publishes the latest APK. Use a feature branch for work that is still in progress.

## Switch between Codex and Claude Code

- When taking turns on one machine, open the same local checkout. Start by checking `git status --short --branch` and reviewing any work in progress. If both agents are editing at once, give them separate worktrees and branches.
- When switching between separate checkouts or cloud sessions, push the current feature branch and pass its name or pull request link to the next agent. Pick up from that branch, which may contain work beyond `main`.
- When handing off, add a short note to the pull request or share it with the next agent. Include the branch, what changed, which checks ran and their results, and the next step or blocker. Keep credentials and pairing data out of Git and handoff notes.
