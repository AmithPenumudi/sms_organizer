# Working in this repo

- `docs/` is the ground truth for this app. Read `docs/01-requirements.md` and `docs/02-architecture.md` before changing code, and the doc for the area you touch.
- If code must differ from the design, update the doc (and add an ADR in `docs/adr/` for a changed decision) in the same PR.
- Follow the step order in `docs/06-implementation-plan.md`; one step per PR, with the tests listed for it in `docs/07-testing.md`.
- Never push to `main`. Work on a branch, push the branch, open a PR, and stop
  there: merging is the repository owner's decision, not the author's, even when
  CI is green. Never force-push `main`, and never merge your own PR unless asked
  to. If a push to a feature branch is rejected because the remote has moved,
  merge `origin/<branch>` and push again rather than force-pushing.
- Hand a task to a session that already knows the area before starting a new
  one. A fresh session re-reads `docs/` and the code it needs from nothing, and
  `docs/07-testing.md` alone is large; a session that did the neighbouring step
  already holds that reading. Start a new one when nothing idle fits the area,
  or when the work needs a container the warm sessions do not have.
- Never commit real SMS data. Test data is synthetic or anonymised.
- Never log message bodies or full phone numbers outside debug builds.
