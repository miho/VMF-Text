# Releasing VMF-Text

The canonical, repeatable process for cutting a VMF-Text release. Higher-level
phase tracking lives in [`ROADMAP.md`](../ROADMAP.md); the per-release checklist
for the version in flight lives under [`docs/releases/`](releases/). This guide is
the *how*; those are the *what / when*.

VMF-Text ships three artifacts from one version
([`config/common.properties`](../config/common.properties) →
`publication.version`):

- `eu.mihosoft.vmf:vmf-text` — core
- `eu.mihosoft.vmf:vmf-text-gradle-plugin` — Gradle plugin
- Gradle Plugin Portal listing `eu.mihosoft.vmftext` (+ its Central plugin marker)

## Maven Central publishing limits (enforced since 2026-10-01)

Maven Central limits publishing **per organization and per calendar month**
(the `eu.mihosoft` organization is shared by VMF-Text, VMF and every other
`eu.mihosoft.*` namespace). The published thresholds are roughly **7 release
events, ~1,167 files and ~78 MB per month**; the
[Usage Center](https://central.sonatype.com/publishing/usage) is the source of
truth and shows the current month, warnings at 75 % / 90 %, and trends. A
release event is one publish operation (one Portal deployment); every file
counts, including POMs, `.asc` signatures, checksums, sources and javadoc jars.
Exceeding a threshold starts a 30-day grace period; afterwards only releases
that would keep the organization over the limit are rejected. Published
artifacts are never removed. Details:
<https://central.sonatype.org/publish/maven-central-publishing-limits/>.

Consequences for this project:

- One VMF-Text release as published in 0.2.2 costs **2 release events** (core
  and gradle-plugin were handed off as separate deployments) and about 76
  files, well under 2 MB. Uploading both modules into the staging repository
  *before* the single `releaseToCentralPortal` hand-off makes it **one** event
  (see §3).
- Release only what is worth sharing; do not release for documentation or
  metadata changes. Pre-release builds go through the snapshot channel below.
- Downloads are not counted.

### Pre-release channel: Central SNAPSHOTs

The Central Portal hosts `-SNAPSHOT` versions at
<https://central.sonatype.com/repository/maven-snapshots/> (enable "SNAPSHOTs"
on the namespace at <https://central.sonatype.com/publishing/namespaces>
first). Snapshots are not validated or signed, are available immediately, are
meant to be overwritten, and are **deleted after 90 days**. **They do not
count toward the monthly limits** — verified 2026-10-20: two `0.2.3-SNAPSHOT`
pushes (a new version and an overwrite, ~40 files each) left the Usage Center's
organization numbers unchanged; the Usage Center lists snapshot traffic under
a separate `eu.mihosoft.snapshots` row. `main` always carries the next
version as `-SNAPSHOT`, so a snapshot push is simply
`sh scripts/publish-central.sh` on `main`. The build targets the snapshot URL
for `-SNAPSHOT` versions (`gradle/publishing.gradle`, repository
`MavenCentral`):

```bash
# config/common.properties → publication.version = 0.2.3-SNAPSHOT (main carries
# the next version as -SNAPSHOT between releases)
sh scripts/publish-central.sh      # uploads core (+ mavenLocal for the plugin build), plugin, marker; no hand-off
```

First run 2026-10-20: `0.2.3-SNAPSHOT` (core, plugin, marker) appeared on
the snapshot repository within a minute and resolved from a consumer whose
only plugin repositories were the snapshot repository and `mavenCentral()`.

For a snapshot build, add this Maven repository to both
`pluginManagement.repositories` and the project's `repositories`. The plugin
classpath and generated models both use VMF's VCollections dependency.

```groovy
maven {
    url = uri('https://central.sonatype.com/repository/maven-snapshots/')
    mavenContent { snapshotsOnly() }
    content {
        includeModule('eu.mihosoft.vmftext', 'eu.mihosoft.vmftext.gradle.plugin')
        includeGroup('eu.mihosoft.vmf')
        includeModule('eu.mihosoft.vcollections', 'vcollections')
    }
}
```

Fallback if snapshots turn out to count: a static Maven repository on GitHub
Pages (publish with `publishAllPublicationsToBuildDirRepository`, commit
`build/artifacts/` to a `maven-repo` branch) — free, unlimited, anonymous
reads, works for the plugin marker — at the cost of discoverability.

## Prerequisites

Release credentials are **not** stored in this repository or on the build
machine — they are kept offline and passed per invocation as Gradle `-P`
properties (see
[ROADMAP → Publishing prerequisites](../ROADMAP.md#publishing-prerequisites)):

- Maven Central Portal: `mavenCentralUsername` / `mavenCentralPassword`
- GPG signing: `signing.keyId` / `signing.password` / `signing.secretKeyRingFile`
- Gradle Plugin Portal: `gradle.publish.key` / `gradle.publish.secret`

Also required: the JDK 21 toolchain (see [`AGENTS.md`](../AGENTS.md)), a clean
working tree on `main`, and CI green on the release commit.

## 1. Prep (on a `release/<version>` branch)

1. Bump `publication.version` in `config/common.properties`. This single
   property drives core, the plugin's dependency on core, the plugin marker,
   the test-suite's plugin classpath and the ArrayLang example.
2. Align the quickstarts in `README.md` and `gradle-plugin/README.md`.
   Keep Central-only examples on an available release until the new artifacts
   resolve, then update their pins in [Post-publish](#6-post-publish).
   Replace the development VMF `0.7.0-SNAPSHOT` pins and the source build in CI
   with a release containing `UndoHistory`, `ChangeRecorder`, `Change.isReplay()`,
   `Changes.maintain()` for single children and lists, delegated queries and
   the fixes for miho/VMF#158, #163 and #165.
   Confirm that the generator, plugin, default runtime and Jackson module
   agree. ANTLR is pinned to `4.13.2`.
3. Finalize the `CHANGELOG.md` entry — date it and list Added / Changed / Fixed.
4. Add the ROADMAP "Ship &lt;version&gt;" section and the per-release checklist at
   `docs/releases/<version>.md`.
5. Open a PR, get CI green, merge to `main`.

## 2. Validate

```bash
sh ./build-and-test-all.sh   # mirrors CI: core → gradle-plugin → test-suite
```

CI runs the same chain on ubuntu + windows, plus the ArrayLang example resolved
from `mavenLocal`. Do not publish unless this is green on the release commit.

Then rehearse the publish itself with the signing key but without Central /
Portal credentials — in `core` and in `gradle-plugin`:

```bash
sh ./gradlew publishAllPublicationsToBuildDirRepository \
  -Psigning.keyId=… -Psigning.password=… -Psigning.secretKeyRingFile=… --no-daemon
```

`build/artifacts/` then holds exactly what would be uploaded. For the plugin
that must be `eu/mihosoft/vmf/vmf-text-gradle-plugin/<version>/` (jar, sources,
javadoc, pom, module) **and**
`eu/mihosoft/vmftext/eu.mihosoft.vmftext.gradle.plugin/<version>/` (the marker
pom, depending on `vmf-text-gradle-plugin`), every file with an `.asc`. No
`-portal` artifact may appear (that was the 0.2.1 defect).

## 3. Publish artifacts (needs the offline credentials)

Mirrors
[ROADMAP → Publish commands (reference)](../ROADMAP.md#publish-commands-reference).

To spend **one** release event instead of two, upload *both* modules into the
open staging repository first and hand off once: run the two `publish…ToMavenCentralRepository`
tasks (core, then gradle-plugin), look up the staging key, then a single
`releaseToCentralPortal`. The deployment then carries all three purls
(`vmf-text`, `vmf-text-gradle-plugin`, the plugin marker). This is scripted:

```bash
sh scripts/publish-central.sh            # upload both, hand off once, review on the Portal
sh scripts/publish-central.sh automatic  # … or publish without the manual click
sh scripts/central-staging.sh repos|status <id>|props   # the read-only helpers it uses
```

For a `-SNAPSHOT` version the same script uploads to the snapshot repository
and stops (no hand-off). The commands below show the per-module form used for
0.2.2.

```bash
# 1) core → Maven Central
cd core
sh ./gradlew publishMavenJavaPublicationToMavenCentralRepository --no-daemon
# look up the open staging repository key first (see below) and pass it:
sh ./gradlew releaseToCentralPortal -PsonatypeNamespace=eu.mihosoft \
  -PrepositoryKey=<key> -PpublishingType=automatic --no-daemon
# (omit -PpublishingType to review + press "Publish" on
#  https://central.sonatype.com/publishing/deployments instead)

# 2) gradle-plugin → Maven Central + Plugin Portal
cd ../gradle-plugin
# publishes the plugin jar AND the plugin marker (both created by
# java-gradle-plugin) — never publish only 'mavenJava'/the jar
sh ./gradlew publishAllPublicationsToMavenCentralRepository --no-daemon
sh ./gradlew releaseToCentralPortal -PsonatypeNamespace=eu.mihosoft --no-daemon
sh ./gradlew publishPlugins --no-daemon
# (no -Pgroup/-Pversion flags needed since 0.2.2 — group/version come from
#  config/common.properties before any plugin reads them)
```

**Staging repository key.** The `releaseToCentralPortal` fallback that hands off
the namespace's *default* repository failed with `HTTP 400` for release
uploads in 0.2.1, so always pass the key explicitly. Find it with the same
token (Bearer = base64 of `mavenCentralUsername:mavenCentralPassword`):

```
GET https://ossrh-staging-api.central.sonatype.com/manual/search/repositories?state=open
→ {"repositories":[{"key":"<key>","state":"open","portal_deployment_id":…}]}
```

The default slot is reused for the next module, so repeat the lookup before
**each** hand-off. After the hand-off the entry moves to `state=released` and
carries the `portal_deployment_id`; the authoritative state and the exact
purls of a deployment come from

```
POST https://central.sonatype.com/api/v1/publisher/status?id=<portal_deployment_id>
→ {"deploymentState":"PUBLISHING|PUBLISHED|FAILED","purls":[…],"errors":{}}
```

`PUBLISHING` can last a while; `repo1.maven.org` serves the files some minutes
after `PUBLISHED`.

## 3b. GitHub-only release (no Maven Central budget)

When a release is worth tagging but not worth one of the organization's
monthly Maven Central release events (0.2.3, 0.2.4 and 0.2.5 were released this way), skip §3
and attach a signed Maven-repository archive to the GitHub release instead:

```bash
# on the release commit, with the signing properties (no Central/Portal creds needed)
P=$(sh scripts/central-staging.sh props | grep signing)
(cd core          && sh ./gradlew clean publishAllPublicationsToBuildDirRepository --no-daemon $P)
(cd core          && sh ./gradlew publishToMavenLocal --no-daemon)   # the plugin build resolves vmf-text:<version> from mavenLocal
(cd gradle-plugin && sh ./gradlew clean publishAllPublicationsToBuildDirRepository --no-daemon $P)
rm -rf build/maven-repo && mkdir -p build/maven-repo
cp -r core/build/artifacts/. gradle-plugin/build/artifacts/. build/maven-repo/
python -c "import shutil; shutil.make_archive('build/vmf-text-<version>-maven-repo', 'zip', 'build', 'maven-repo')"
gh release create v<version> --target main --title "…" --notes-file <notes> build/vmf-text-<version>-maven-repo.zip
```

Keep the `publishToMavenLocal` call a separate invocation: a task list that
contains `publishToMavenLocal` disables every `Sign` task of that invocation
(`gradle/publishing.gradle`), so combining it with the BuildDir publish would
produce an unsigned archive. The 0.2.3 archive: 81 files, 11 `.asc`
signatures (jar, pom, module × core and plugin, plus the marker POM).

Consumers unzip it and add `maven { url = uri("file:///…/maven-repo") }` to
`pluginManagement.repositories` and `repositories`. The same content stays
available as `<version>-SNAPSHOT` on the Central snapshot repository for 90
days. Record "GitHub release only" in the CHANGELOG `Publish` note; the README
quickstart keeps pointing at the latest version on Maven Central.

## 4. Tag + GitHub release

```bash
git tag -a v<version> -F <annotated-message>   # summary + Added/Changed/Fixed
git push origin v<version>
gh release create v<version> --target main \
  --title "v<version> — <headline>" --notes-file <notes>
# add --draft to stage the notes first, then publish once artifacts are live
```

The tag and draft can be cut *before* the artifacts are published; publish the
GitHub release only once the Central + Portal artifacts resolve.

## 5. Verify

- Central: `eu.mihosoft.vmf:vmf-text:<version>` and
  `…:vmf-text-gradle-plugin:<version>` visible on `repo1.maven.org`.
- Plugin marker resolves — `plugins { id "eu.mihosoft.vmftext" version "<version>" }`
  from a clean consumer whose `pluginManagement` lists `mavenCentral()` **only**
  (no `gradlePluginPortal()` fallback — that fallback hid the missing 0.2.1
  marker). `repo1.maven.org` must show
  `eu/mihosoft/vmftext/eu.mihosoft.vmftext.gradle.plugin/<version>/`.
- Plugin Portal listing approved (secondary channel; can lag Gradle's review).
- Smoke-test a clean consumer project against Central-only resolution.

## 6. Post-publish

- Flip the `CHANGELOG.md` entry's "Publish (pending)" note to "Published"
  (coordinates + tag link), mirroring the previous release entry.
- Check off the ROADMAP "Ship &lt;version&gt;" boxes.
- Bump the plugin pin in `examples/java8-roundtrip` and
  `examples/java24-roundtrip` (CI's Central-only smoke test of the published
  artifacts) and the `examples/README.md` table to the new version; CI must stay
  green.
- Close the release tracking issue.
- Delete the merged `release/<version>` branch (local + `origin`); the tag
  preserves the commit.
