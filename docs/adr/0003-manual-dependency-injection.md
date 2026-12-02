# 0003. Manual dependency injection
Date: 2026-12-02 · Status: Accepted

## Context
One developer, ~25 bindings in v1. Hilt adds annotation processing, build time and AGP-version coupling.

## Decision
A hand-written `AppContainer` created in `Application.onCreate()`, with lazy properties. Receivers, workers and ViewModel factories read from it.

## Consequences
- Simple, no codegen, easy to read.
- Some boilerplate in ViewModel factories.
- Revisit (switch to Hilt) if bindings exceed ~40 or scoping gets complex. Interfaces make the switch mechanical.

## Alternatives considered
- Hilt: standard but heavier. Koin: runtime resolution errors.
