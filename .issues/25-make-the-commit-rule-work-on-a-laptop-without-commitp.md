# Make the commit rule work on a laptop without commitp

## Context

The Commits rule in `AGENTS.md` says to use `commitp -m "..."`.
`commitp` is only on the seeq-laptop branch of the configs repo (configs
commit 8b70866 took it off main), so on the other laptop the command is
not found.

## Acceptance criteria

- [ ] The Commits rule works on a laptop without `commitp`

## Plan

## Log

- 2026-12-30: `commitp` is now gone from the rebuilt MacBook Pro too, so the rule
  fails on every machine.
