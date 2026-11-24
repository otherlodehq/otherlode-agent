---
status: accepted, amends ADR 0063
---

# GitLab uploads each release, and GitHub copies it

Decided on 2026-11-24. GitHub flagged the `otherlodehq` org as spam on 2026-11-20, and since then no Actions run starts and signed-out visitors cannot see the repositories. The agent's release ran only on Actions, so 0.1.1 could not be published.

Central accepts a version once, so one host must do the upload. The GitLab mirror at `gitlab.com/otherlodehq/otherlode-agent` does it. `scripts/release.sh` pushes `master` and the `vX.Y.Z` tag to origin and then to the `gitlab` remote. On the tag, `.gitlab-ci.yml`:

- repeats the guard: the tag equals `gradle.properties`, is no SNAPSHOT, sits on `master` and has a changelog section, and `AUTOMATIC` waits for a published release;
- runs the suite on JDK 17, 21 and 25 and the JaCoCo check, as CI does, on GitLab's medium runner, which matches the 4-CPU runner GitHub gave the suite;
- checks the wrapper jar against a pinned SHA-256, builds and checks the deployment, writes a marker to the project's package registry, then makes the one upload, signed with the release key;
- stores the jar, its `.asc` and `SHA256SUMS` in the package registry, after checking they are the deployment's copies, whenever the upload's log names a deployment, even when the upload then fails;
- under `USER_MANAGED`, waits for a person to publish the deployment and run `central-check`, which compares Central's files with the stored ones;
- then creates the GitLab release, with the changelog section and links to the three files.

The release workflow on GitHub uploads nothing. A maintainer runs it by hand on the tag once GitHub runs Actions again. It downloads the jar and `.asc` from Central, checks the signature names the release subkey and primary key, and creates the GitHub release with the same files. Nothing is rebuilt, since a rebuild could differ from the jar Central serves.

The JDKs are pinned by SHA-256: the Temurin 21 image by digest, and 17 and 25 as the tarballs the official images name. Toolchain auto-download is off, so the build never fetches a JDK of its own choosing.

A `rehearsal-<n>` tag uploads `0.0.0-rehearsal.<n>` with no tests, stores its files, and drops the deployment once the Portal validates it. `rehearsal-<n>-full` runs the tests first. A rehearsal creates no GitLab release. No branch push starts a pipeline, which keeps CI use to one run per release or rehearsal.

The signing key, its passphrase and the Central token are protected, masked project variables scoped to the `release` environment, and only the upload job names that environment. The test jobs, which run downloaded compilers and the code under test, never see them.

## Considered options

- **Upload from a maintainer's machine.** Rejected: the build would carry whatever that machine holds, and nothing records what built the files.
- **Upload from both hosts.** Rejected: Central refuses the second upload of a version, or holds two deployments to drop one by hand.
- **Rebuild on GitHub for the GitHub release.** Rejected: the jar could differ from Central's, and the signing key would be needed on two hosts.
- **The `release` keyword with GitLab's CLI image.** Rejected: the job calls the Releases API with its job token, from the image the other jobs use.
- **A GitLab rehearsal that creates a release.** Rejected: a public release object for every rehearsal is noise, and the API call is the same one each release makes.

## Consequences

- Protected variables reach only protected refs, so `v*` and `rehearsal-*` are protected tags in the GitLab project. The GitHub `release` environment's Central and signing secrets serve only the GitHub rehearsal.
- On GitHub the 0.1.0 release ran about two runner-hours: three test legs of 24 to 30 minutes, a 35-minute JaCoCo check and a 3-minute upload. On GitLab's medium runner that is a large share of the free tier's monthly compute minutes, so a full rehearsal and a release in one month may not both fit.
- A new wrapper jar fails the release until its SHA-256 is re-pinned, after a check against Gradle's published wrapper checksums.
- A rehearsal number must be one the Portal has not seen, since a dropped deployment may keep its version. `rehearsal-<n>` and `rehearsal-<n>-full` upload the same version.
- The release's CI minutes come from GitLab's free tier, shared with the collector's pipeline.
- The docs name Central first, then the GitLab release, then the GitHub release.
