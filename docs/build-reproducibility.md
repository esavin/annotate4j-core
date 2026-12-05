# Reproducible Build and Pinned Toolchain — annotate4j-core

> How the build toolchain is pinned and how the JAR is kept byte-reproducible
> (issue 34). Read this before upgrading Maven, the JDK or any build plugin.

## What is pinned, and where

| Tool / plugin | Version | Where it is pinned |
| --- | --- | --- |
| Maven | `3.9.12` | Maven Wrapper — `.mvn/wrapper/maven-wrapper.properties` (`distributionUrl`); use `./mvnw`, not a system `mvn` |
| JDK | `21` or newer | CI — `java-version: '21'` in `.github/workflows/build.yml`; locally enforced by `maven-enforcer-plugin` (`requireJavaVersion [21,)`) |
| Maven (minimum) | `3.9.6` | `maven-enforcer-plugin` (`requireMavenVersion`) in `pom.xml` — guards direct `mvn` runs without the wrapper |
| `maven-enforcer-plugin` | `3.7.0` | `pom.xml` |
| `maven-clean-plugin` | `3.5.0` | `pom.xml` |
| `maven-resources-plugin` | `3.5.0` | `pom.xml` |
| `maven-compiler-plugin` | `3.16.0` | `pom.xml` |
| `maven-jar-plugin` | `3.5.1` | `pom.xml` |
| `maven-surefire-plugin` | `3.2.5` | `pom.xml` |
| `maven-failsafe-plugin` | `3.2.5` | `pom.xml` |
| `jacoco-maven-plugin` | `0.8.13` | `pom.xml` |
| `spotbugs-maven-plugin` | `4.9.8.0` | `pom.xml` |
| `maven-javadoc-plugin` | `3.11.2` | `pom.xml` |

Every plugin the build runs is declared with an explicit `<version>` in `pom.xml`, so
the build does not depend on the plugin defaults bundled with whatever Maven happens
to be installed on the machine or the CI image.

## Reproducible JAR

`pom.xml` sets `project.build.outputTimestamp` (`2026-01-01T00:00:00Z`). All archive
entries in the built JAR carry this fixed timestamp instead of the build time, so two
clean builds of the same commit with the same toolchain produce a **byte-identical**
JAR.

The property is enforced by `scripts/verify-reproducible-build.sh`: it runs two clean
`-DskipTests package` builds and fails when the SHA-256 checksums of the JAR differ.
CI runs this script as a dedicated step (see `.github/workflows/build.yml`); it can
also be run locally:

```sh
scripts/verify-reproducible-build.sh        # uses ./mvnw by default
MVN=mvn scripts/verify-reproducible-build.sh # or force a specific Maven launcher
```

## How to update pinned versions

Updates are deliberate, not automatic — there is no bot bumping versions. To upgrade
Maven, the JDK or a plugin:

1. **One change per commit.** Bump a single version (or one tightly coupled group,
   e.g. surefire + failsafe) so a regression is attributable to one change.
2. **Review the changelog / release notes** of the new version before bumping.
   For the pinned Maven plugins the release notes are at
   <https://cwiki.apache.org/confluence/display/MAVEN/Index+of+Plugins>; for other
   plugins use their respective release pages.
3. **Maven itself** is bumped by regenerating the wrapper with the same distribution
   type, e.g. `mvn wrapper:wrapper -Dtype=only-script -DmavenVersion=<new-version>`,
   which updates `.mvn/wrapper/maven-wrapper.properties`. Keep the
   `requireMavenVersion` floor in `pom.xml` at or below the pinned version.
4. **JDK updates** change `java-version` in `.github/workflows/build.yml`; raise the
   `requireJavaVersion` floor and `maven.compiler.release` only when the project
   deliberately moves to a newer Java release.
5. **Verify before committing:**
   - `mvn clean verify` (or `./mvnw clean verify`) — tests, JaCoCo coverage gate and
     SpotBugs check must stay green;
   - `scripts/verify-reproducible-build.sh` — the JAR checksum must stay identical
     across two clean builds.
6. **Document** the new version in the table above in the same commit.

*Last updated: 2026-12-05*
*Areas: annotate4j-core*
