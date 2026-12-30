# Release the fix for babashka 1.13.232

## Context

0.1.0-alpha.2 reports every test file as unreadable on babashka 1.13.232 and
later, so no tests run. Commit 1cc93f6 on `main` fixes it, and the fix is
listed under Unreleased in `CHANGELOG.md`. Kira's Mac has babashka 1.13.233,
and home-opds pins alpha.2, so its tests won't run through volley there until
a new version is out. That was worked out from the changelog and versions on
2026-12-30, not by running the home-opds tests.

## Acceptance criteria

- [ ] A release containing 1cc93f6 is on Clojars
- [ ] home-opds pins that release and its tests run on babashka 1.13.233

## Plan

## Log
