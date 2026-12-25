# Claude Code project configuration

Claude Code reads this folder when it works in this repo, so a fresh checkout
needs no setup.

`commands/` holds two slash commands, `/deep-review` and `/chunked-build`.

`skills/` holds the skills those commands use. Some are copied from other
projects:

| Skill | Source | Licence |
| --- | --- | --- |
| `grilling`, `domain-modeling`, `grill-me`, `grill-with-docs` | https://github.com/mattpocock/skills | MIT, `LICENSE` beside each |
| `unslop` | https://github.com/cursor/plugins/tree/main/pstack/skills/unslop (`70b2dc8`) | MIT, `LICENSE` beside it. Cut down to a short list of what to avoid |
| `nightwork` | Written for these repos. Runs `/chunked-build` unattended from a brief that `grilling` has questioned, and ends with an `unslop` report | n/a |
| `power-mode` | Written for these repos. Routes a task to a playbook and names the file for each command and skill above, so a mention mid-sentence still finds it | n/a |
| `copy-style` | Written for these repos. What customer-facing copy must not say: web UI strings, customer docs, site pages and emails | n/a |

Only the skill prompts and their format references are copied from upstream.

`shared-files` lists the paths that every otherlode repo carries as an exact
copy of this repo's, such as these skills and commands. **Edit a shared path
here and land it, then run `.claude/copy-shared.sh <this checkout>` in each
other repo.** The `Claude config` workflow runs in every repo and fails when:

- a copy differs from this repo's master (`check-shared.sh`)
- a tracked text file has an em dash (`check-prose.sh`)
- a script here fails its tests (`tests/test_scripts.py`)
- a commit message carries a session id or link. `.githooks/commit-msg` refuses
  such a commit locally, once the session-start hook in `settings.json` has
  turned it on.

Two scripts are for a session to run, and no workflow does:

- `check-comments.py` lists changed comments that are too long or that date the
  code. It can't tell whether a comment is worth having.
- `repo-state.sh` prints a table of what each repo has that origin doesn't.
