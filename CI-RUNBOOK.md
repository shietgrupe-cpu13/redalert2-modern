# CI runbook: public engine, private inputs, three build configurations

This is the operating procedure for building this port (and its mod-capable
variants) on GitHub Actions. It follows the recompilation architecture used in
AoE2HD and AoMEE: a public engine repository, private storage for restricted
build inputs, and free public runners doing the heavy compilation.

## 1. The repositories

| Repository | Visibility | Holds |
|---|---|---|
| `shietgrupe-cpu13/redalert2-modern` | public | the engine source, the build system, the tests, the harness |
| `shietgrupe-cpu13/RA2ModernFiles` | **private** | authorized game files, Ares sources and binaries, dependency tarballs, IDA exports, test assets, restricted build outputs |

Nothing restricted ever lands in the public repository, in a public artifact,
or in a public release.

## 2. The three build configurations

One engine repository, three configurations - never a duplicated engine:

| Configuration | Inputs | Where the output goes |
|---|---|---|
| **Vanilla** | this repository only | **private** (`RA2ModernFiles`), as every APK (PLAN2.md) |
| **Phobos** | this repository + the Phobos sources (public, GPL-3.0) | **private** (`RA2ModernFiles`); keep Phobos's notices |
| **Ares+Phobos** | the above + Ares inputs from `RA2ModernFiles` | **private storage only**, for personal testing until the Ares licensing is resolved |

Every APK release and APK build artifact is private, including Vanilla and
Phobos (PLAN2.md section 0); the public repository keeps only the engine source,
public-safe tests and the workflow definitions. The Ares tree is
BSD-4-Clause and cannot be combined into a distributed GPL build (its
advertising clause; Lastowl's README says the same). Its outputs are
uploaded to the private repository, never published.

## 3. Secrets and pinned inputs

- `RA2_PRIVATE_TOKEN` - one fine-grained personal access token with
  **Contents: read and write** on `RA2ModernFiles` only (everything else
  none). The same secret fetches the private inputs and uploads the restricted
  outputs; no second write token exists. It is a repository secret of the
  public repo (verified by `gh secret list`, 2026-12-16).
- Every private input is referenced by an exact revision (a tag or a commit
  SHA) in `inputs.lock`, never a moving branch.
- The workflow checks out private inputs only on trusted events (`push`,
  `workflow_dispatch`), never on `pull_request` from forks.

## 4. Runner and job layout

Public GitHub-hosted runners do all compilation (the owner's machine is not
used for heavy builds):

1. `vanilla` - the existing `android` workflow (arm64 + combined + apk).
2. `phobos` - same build with the Phobos extension sources from the public
   Phobos repository at a pinned tag.
3. `ares-phobos` - fetches the Ares inputs from `RA2ModernFiles` with the
   token, builds for personal testing, and uploads the APK to `RA2ModernFiles`
   with the same token (never as a workflow artifact).

The workflow's own `permissions:` stay `contents: read`: the private access is
the secret's, not the `GITHUB_TOKEN`'s.

## 5. Security rules (audited)

- Trigger only `push` to `android-port` and `workflow_dispatch`. A fork's PR
  gets no secrets (GitHub does not expose them to `pull_request`), and we do
  not use `pull_request_target` with a checkout of the PR's code.
- Never echo an input or a token: no `set -x` around the fetch, no listing of
  private files, no paths with the token in the URL (use the Authorization
  header or `gh` with the env token).
- Caches: only public toolchain sources are cached (`~/ra2-toolchains`); the
   private inputs are never cached, so nothing restricted sits in the cache
   service.
- `save-state`/artifact retention: the Ares-linked APK is not uploaded as an
   artifact; it goes straight into `RA2ModernFiles`.
- The logs are reviewed for leakage (file names are fine; file contents and
  tokens are not).

## 6. The CI waiting rule

Dispatch once (push or `workflow_dispatch`), start exactly one completion
watcher (`gh run watch <id> --exit-status --interval 45` in the background), and
do not poll repeatedly. Development resumes when the watcher reports a
terminal result. One run and one watcher per change set.

## 7. Local workspace

Everything local stays on `E:` (`E:\RA2DEC`, `E:\IronHarborLogs`, the reference
checkouts under `E:\RA2DEC\.reference`, which are gitignored).

## 8. Licensing and notices

- This repository and Phobos: GPL-3.0 (keep the notices; the APK's source must
  stay available).
- Ares and ra2yr-ares: BSD-4-Clause - personal builds only, never distributed.
- YRpp: unlicensed - reference reading only, never copied.
- No game assets in any build; the game data comes from the player's own
  installation.

## 9. Current status

- The private repository exists (`RA2ModernFiles`).
- The Vanilla and combined Android build is green on the public runners.
- The Phobos and Ares+Phobos workflows are designed here; the first is wired
  once the Phobos port gate M0-M3 engine wiring lands (docs/MOD-PORT-ROADMAP.md).
- The secret `RA2_PRIVATE_TOKEN` is configured; the private-input job was
  dispatched and its first run failed only because the workflow asked for a
  differently named secret (`RA2MODERN_FILES_TOKEN`), now corrected.
