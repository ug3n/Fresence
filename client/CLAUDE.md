# client/

Contributor rules, recipes with exemplars, module map and the naming rule are in `client/README.md`; each module has its own README. Module behaviour is in the private notes checkout (CLAUDE.local.md), `slopdocs/app.md`. The `merge` skill reviews every batch against the rules in `client/README.md`.
Agent-only rules:

- A test pins what should happen and fails without the change. A fix has a test named after the symptom, or a `No-Test:` trailer.
- A new `arch-test` baseline entry is not a fix: change the code, or lower the ceiling when the code it counted is gone.
