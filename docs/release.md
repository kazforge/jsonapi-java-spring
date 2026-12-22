# Spring release lifecycle

Spring releases independently from Core. Version semantics and the no-BOM decision
are recorded in [ADR 0006](adr/0006-independent-spring-release-lifecycle.md).

## Release flow

1. On pushes to `main`, the [Release workflow](../.github/workflows/release.yml) runs
   Release Please to maintain a release PR with the root version, manifest and changelog
   and updates the Spring versions in the installation guide. To request a specific version,
   keep `Release-As: <version>` on its own line in the squash commit body on main.
   This opens a release PR without publishing artifacts. Review the generated version changes
   and release notes, and require green minimum/current CI and Sonar.
2. Merge the release PR only when product readiness and documentation are approved.
   This creates the `v<version>` tag and GitHub Release.
3. When `kazforge-release[bot]` publishes a stable GitHub Release, a separate run tests
   the tagged commit with both Spring lanes. Once CI passes, the publish job
   checks the tag, commit and project version. It builds and signs
   publications, attests primary JAR provenance and SBOMs, and uploads the bundle for
   automatic Central publication.

Publish `com.kazforge:jsonapi-java-spring-webmvc`, `com.kazforge:jsonapi-java-spring-boot-starter`
and `com.kazforge:jsonapi-java-springdoc` in one bundle. Each gets sources, Javadocs, POM,
Gradle metadata, a signed `cyclonedx.json` classifier and a primary JAR attested against its own
SBOM. Each SBOM covers the artifact's production dependencies. The adapter stays
Jackson-neutral and consumes the published Core API/query baseline in the catalog; Spring's
version is independent.
The first release requires Spring Framework 7.0.9 or later in the supported 7.0.x line,
both as the supported minimum and the declared WebMVC API dependency. See
[compatibility](architecture.md#compatibility) for the minimum/current test policy.

Before announcing availability, verify Central publication, signatures and GitHub
attestations for all three artifacts. Test a clean Boot app with the starter, with and
without Springdoc, and a standalone MVC app with its chosen runtime using only Central.
When the Core baseline changes, update the public guide's compatibility table, dependency
examples, and versioned Core links in the same release PR. Release Please updates Spring versions,
not Core versions or links.
A GitHub Release or successful upload alone does not confirm Central availability.

## Recovery

- Release PR conflict: resolve against release-please's proposal and re-review the version.
- If Release Please failed before creating the tag or release, retry that job.

For an existing tag, open the `Release` run triggered by the published GitHub Release.
Check its upload log, the Central Portal and the version's coordinates on Maven Central.
If you confirm nothing reached Central, fix the cause and choose **Re-run failed jobs**
on that run. Leave the tag in place.

Never repeat an upload that's pending, published or uncertain. Wait for pending deployments
and resolve any uncertainty with Sonatype. If only docs failed, retry just that job.
Published artifacts and tags are immutable. Corrections require a new Spring version.
