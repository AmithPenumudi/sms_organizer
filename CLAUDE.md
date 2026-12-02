# Working in this repo

- `docs/` is the ground truth for this app. Read `docs/01-requirements.md` and `docs/02-architecture.md` before changing code, and the doc for the area you touch.
- If code must differ from the design, update the doc (and add an ADR in `docs/adr/` for a changed decision) in the same PR.
- Follow the step order in `docs/06-implementation-plan.md`; one step per PR, with the tests listed for it in `docs/07-testing.md`.
- Never commit real SMS data. Test data is synthetic or anonymised.
- Never log message bodies or full phone numbers outside debug builds.
