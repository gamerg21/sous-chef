# Working on Sous Chef

Sous Chef is a self-hostable kitchen app: Next.js, React 19, TypeScript,
Tailwind, and local SQLite. Convex runs only the optional recipe community.
Use Node.js 22.18+ and the exact pnpm version in package.json via Corepack.

## Start here

Read [README.md](README.md), [DEPLOYMENT.md](DEPLOYMENT.md), [DOCKER.md](DOCKER.md),
and [community operations](docs/COMMUNITY.md). Existing data migration is covered
in [SQLITE_MIGRATION.md](docs/SQLITE_MIGRATION.md). Before using a Convex skill,
read [.agents/skills/README.md](.agents/skills/README.md).

## Boundaries

- Private domain functions, auth, schema, and storage: `src/server/kitchen/`.
- UI/routes: `src/app/`, `src/components/`; HTTP hooks: `src/lib/kitchen/`.
- `convex/` contains community accounts/publications only. Never move private
  kitchen state there or require community connectivity for local startup.
- Preserve household membership/roles, unit conversion, and atomic inventory
  deduction. Reuse the typed local API and validators.
- SQLite schema descriptors use indexed JSON records. Treat changes as persistent
  schema migrations; never drop data to make a build pass.
- Keep Convex Auth providers and signing keys intact for community accounts.
- Preserve standalone Next.js output and runtime `/api/config`; no static export.
- Reuse UI primitives and verify affected interactions in a browser.
- Preserve unrelated work, environments, databases, backups, and branding assets.

## Verification

`pnpm dev` starts only Next.js. `pnpm dev:backend` is community-only and must
identify its deployment first. Run appropriate `pnpm test`, `pnpm type-check`,
`pnpm lint`, and `pnpm build`. Vitest covers `tests/` (including SQLite integration)
and `convex/**/*.test.ts`. Documentation changes need `pnpm check:docs` and
`git diff --check`. Doctor checks configuration, not login or email delivery.

Backend deployment, frontend deployment, and end-to-end acceptance are separate.
Do not deploy a community backend merely to test local kitchen/docs changes.

## iOS versions and build numbers

The iOS app's version (`MARKETING_VERSION`) and build number
(`CURRENT_PROJECT_VERSION`) live in the SousChef target of
`ios/SousChef.xcodeproj/project.pbxproj`, and that file is the source of truth.

- Build numbers are plain integers that go up by one for every upload: 1, 2, 3.
  Never use dates, timestamps, or command-line overrides such as
  `CURRENT_PROJECT_VERSION=…`, and don't let Xcode's export options manage the
  number (`manageAppVersionAndBuildNumber` stays `false`).
- Before each TestFlight or App Store upload, increment the build number in the
  project file and commit it with the upload, so the next upload continues from it.
- Every uploaded build gets testing notes: add an entry to
  [ios/TESTFLIGHT.md](ios/TESTFLIGHT.md) in the same commit, following the
  shape at the top of that file: "What to test (please focus here)" and
  "Fixes to verify" lists covering only that build's changes, kept short. The
  upload script refuses to run without one, adds the build line and feedback
  ask, and copies it into the build's "What to Test"; preview it with
  `pnpm ios:testflight print [build]`.
- Build numbers keep counting up across versions; never reset them to 1 when
  the version changes (1.1.2 was build 25, 1.2.0 continued at 26).
- The ShareExtension and SousChefWidgets targets carry the same
  `MARKETING_VERSION` and `CURRENT_PROJECT_VERSION` as the app; change all
  three targets together or the upload is rejected.
- App Store Connect rejects a build number that isn't higher than the last one
  uploaded for that version. If an upload is rejected or you don't know the last
  number, ask the maintainer instead of guessing.
- App Intent titles, descriptions and phrases can't mention Apple trademarks
  such as "Apple" or "Siri"; uploads fail with ITMS-90626.
- Upload with `pnpm ios:testflight upload` ([scripts/testflight.mjs](scripts/testflight.mjs)).
  It archives, uploads with the checked-in `ios/ExportOptions.plist`, waits for
  processing, and sets the testing notes; `pnpm ios:testflight notes [build]`
  and `pnpm ios:testflight status` also work on their own. It signs in with the
  Sous Chef team's App Store Connect API key, kept outside the repository: the
  .p8 in `~/.appstoreconnect/private_keys/` and its IDs in
  `~/.appstoreconnect/sous-chef.json`. The `ASC_KEY_ID`/`ASC_ISSUER_ID`
  variables in the maintainer's shell belong to another team; don't use them.
- In `ios/ExportOptions.plist`, never add `testFlightInternalTestingOnly`: it permanently limits a build to
  internal testers, so it can't go to external testers or App Review.

## iOS release branches

Full policy: [docs/IOS_RELEASE_BRANCHES.md](docs/IOS_RELEASE_BRANCHES.md).

- Each iOS version has `beta/ios-X.Y.Z` (cut from `main`; features and fixes
  merge in by PR; every TestFlight build) and then `release/ios-X.Y.Z` (cut when
  testing ends; fixes only; the App Review build).
- After approval, PR `release/ios-X.Y.Z` into `main`, tag it `ios-vX.Y.Z`, and
  delete both branches. Hotfixes cut `release/ios-X.Y.(Z+1)` from that tag.
- Web and server code goes into `main` in its own PR, never first on an iOS
  branch; merge `main` into the iOS branch to pick it up.

## Release notes

- Keep [CHANGELOG.md](CHANGELOG.md) as the detailed engineering record:
  implementation details, migrations, tests, operations and dependency changes
  belong there.
- Every customer-visible iOS change in an App Store version must also be
  summarized in [ios/RELEASE_NOTES.md](ios/RELEASE_NOTES.md), the only source
  for the App Store's "What's New".
- Those notes say what a customer can do, notice or retry. Include
  recognizable bug fixes, but never architecture, frameworks, vendors or other
  implementation detail.
- Generate the App Store copy with
  `pnpm ios:release-notes <version>[,<version>…]`, listing every version the
  build covers. The output is compact by design, one short line per feature;
  `--full` prints every detail. Update the source and regenerate instead of
  hand-editing a different version in App Store Connect.
- TestFlight builds are not App Store releases; don't describe TestFlight
  availability as a release.

## Installed skills

The canonical skill files live in `.agents/skills/`; `.claude/skills/` links to
those same directories. `skills-lock.json` records upstream provenance. Keep the
Convex-managed block below and generated skill content intact when updating
project guidance. See the skills README for update and integrity checks.

<!-- convex-ai-start -->
This project uses [Convex](https://convex.dev) as its backend.

When working on Convex code, **always read `convex/_generated/ai/guidelines.md` first** for important guidelines on how to correctly use Convex APIs and patterns. The file contains rules that override what you may have learned about Convex from training data.

Convex agent skills for common tasks can be installed by running `npx convex ai-files install`.
<!-- convex-ai-end -->

## Machine routing

Two machines share this repo through GitHub: t3-dev (Linux) is the primary
machine for web, server, Convex, docs and shared code; George's MacBook handles
everything that needs Xcode.

- iOS work starts on the MacBook: `ios/` (`ios/SousChef.xcodeproj` with the
  SousChef, ShareExtension and SousChefWidgets targets and the SousChefTests and
  SousChefUITests suites), simulators, device testing, signing, TestFlight, App
  Store Connect and App Store metadata, screenshots and submission.
- Mac-only commands: the `xcodebuild -scheme SousChef` simulator build and
  test commands in [ios/README.md](ios/README.md) (run from `ios/`), and
  `pnpm ios:testflight upload`, `notes`, `status` and `review`.
- Mixed work: change and commit the web/server side on t3-dev, push the branch,
  then hand off to the MacBook environment (T3 Linked environments) naming the
  branch and what to build, run or verify. The Mac pulls from GitHub; never
  assume files that exist only on t3-dev. The iOS release-branch rules above
  still apply.
- If the MacBook is unreachable (asleep or off Tailscale), stop and report;
  never attempt iOS builds, simulators or uploads on Linux.
- Never put credentials or secrets in the repo or in handoff messages. The App
  Store Connect key stays on the Mac in `~/.appstoreconnect/`.
