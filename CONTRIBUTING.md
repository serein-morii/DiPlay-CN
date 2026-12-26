# Contributing to DiPlay

Thanks for helping. One idea per pull request keeps review fast.

**Quick path:** search → branch from `main` → code and test → open a pull request → wait for CI and review.

Write issues and comments in the language you are comfortable with. Commits and pull request titles are in **English**, so that everyone can search them.

DiPlay focuses on **BYD** cars. Other head units may work, but they are not a supported target (see the [README](README.md)). A change for one head unit must not change anything for the others.

## 1. Before you code

1. Search the [issues](https://github.com/shihabal3amri/DiPlay/issues) and the [open pull requests](https://github.com/shihabal3amri/DiPlay/pulls). Join an existing thread instead of opening a duplicate.
2. Report bugs with the [connection problem](https://github.com/shihabal3amri/DiPlay/issues/new?template=connection.yml) form or the [other bug](https://github.com/shihabal3amri/DiPlay/issues/new?template=bug.yml) form. Attach the diagnostic report as a file; pasted text gets cut off.
3. For a large feature or a redesign, open an issue first. A pull request of a few hundred lines can be reviewed; one of several thousand usually has to be split.
4. Test while parked. Remove passwords and personal data from a report before you upload it ([SECURITY.md](SECURITY.md), [docs/PRIVACY.md](docs/PRIVACY.md)).

| Topic | Where |
|------|--------|
| Build the app (`mobile`) | [docs/BUILD.md](docs/BUILD.md) |
| Settings, strings, layout and the check command | [AGENTS.md](AGENTS.md) |
| Manual checks on a head unit | [docs/TESTING.md](docs/TESTING.md) |
| CI (tests, lint, debug builds) | [`.github/workflows/android.yml`](.github/workflows/android.yml) |

## 2. Branch and commits

Branch from the latest `main` in your fork. A name such as `fix/wifi-reconnect` or `feat/settings-search` is enough.

- Say in the subject what changes, and in the body why. A prefix such as `fix:` is fine but not required.
- Refer to an issue with `Refs #123`. Issues stay open until the fix is released and confirmed, so please do not write `Fixes #123`: GitHub would close the issue at the merge.
- Do not commit secrets, diagnostic reports, APKs, planning notes or large images.

## 3. What makes a change easy to merge

- **Checks:** run the command from [AGENTS.md](AGENTS.md) before you open the pull request. Add a test that fails without your change.
- **Defaults:** nobody should see a difference unless they turn it on, or the change is plainly a bug fix. A feature that depends on specific firmware is off by default or limited to that head unit, and is marked experimental.
- **Settings:** every new `settings_*` string needs a translation in every locale folder; a test checks this. If you cannot translate, say so in the pull request.
- **Build files:** changes to Gradle files, workflows, scripts, the manifest, permissions or dependencies need a reason in the description, and are reviewed more strictly.
- **Evidence:** say what you ran, on which car and head unit, and in which connection mode. "Not tested on a car" is a perfectly good answer; a test you did not run is not.

## 4. Open a pull request

Open it against `main` and fill in the template. Leave **Allow edits by maintainers** on, so that small fixes and merges with `main` can be made on your branch.

CI for a first contribution starts after a maintainer has approved the run. Fix problems on the same branch and answer review comments on the pull request. There is no fixed time for a review or for the next release.
