# tenavu-circuit-breaker: project context

A Mule 4 extension that stops calling a backend whose recent failure rate is too high. It opens the circuit
on a sliding-window failure rate and keeps the state in the runtime's persistent Object Store, which
CloudHub 2.0 shares across an application's replicas only with Object Store v2 or in Runtime Cluster Mode. Mule developers add it to an application as a Maven
dependency.

## Technology

Stack: Mule 4, Mule SDK for Java, Java 17, Maven, GitHub Actions
Standards: none
Delivery: B package (Maven Central, `com.tenavu`)
Model: 2 release PR
Integration branch: `main`
Data: none
Spec: OpenSpec, see openspec/
Tracker: Linear brunosouzas, team SW, label mulesoft
Approver: brunosouzas
Docs: README.md, docs/, AGENTS.md; external: `tenavu/site` (brunosouzas), brain vault 10-personal/projects/mulesoft/tenavu/
Article: none

- Build: `mvn clean verify` (Java 17, Maven 3.9; `mise.toml`)
- Test: `mvn clean verify` and `openspec validate --all --strict`; the JUnit tests and the
  line-coverage gate. The MUnit suite under `src/test/munit` is not run by the default build
  (see `pom.xml`)
- CI (`.github/workflows/ci.yml`, reusable workflows of `tenavu/.github`): the build, `openspec
  validate` and `actionlint` on every pull request, with no secret, and `unit / verify` (profile
  `unit`, the JUnit tests alone)
- Required checks on `main`: `build / verify`, `openspec / validate`, `workflows / lint`. Renaming a
  job changes the ruleset
- Run locally: not applicable; the example application is `tenavu/tenavu-examples` (`charge-card` in
  `src/main/mule/impl/payments.xml`)
- Deliver and verify: docs/release.md. release-please opens the release pull request, its merge makes
  the tag, `release.yml` publishes to Maven Central only when the repository variable
  `MAVEN_CENTRAL_PUBLISH` is true (on since 2.1.0)

## Rules for this repository

- How to use the connector will be on tenavu.com, from `tenavu/site` (`content/docs/`), in English and
  Portuguese. Until those pages exist, the README says how to use it. A change that a user must learn has its
  pull request there too.
- Open source only: the build and every test run on Mule CE from public repositories, with no credential,
  licence or enterprise artifact, and nothing is published to Anypoint Exchange. `.mvn/settings.xml` stays
  without servers. The one exception is the deploy step of `snapshot.yml` and `release.yml`, which passes the
  settings `setup-java` writes with the Central token.
- The version line goes on from the tags already in the history (`v1.0.0` to `v2.0.1`, made before the
  connector joined tenavu under the name `mule4-circuit-breaker`): never move or delete them. Nobody edits
  the version by hand; release-please sets it.
- No `parent` POM shared with the other connectors; repeated CI and release steps are reusable workflows in
  `tenavu/.github`.
- Public names (XML prefix `tenavu-circuit-breaker`, the operation, Java packages under `com.tenavu`, the error
  type `TENAVU-CIRCUIT-BREAKER:OPEN`) do not change once a version is on Maven Central: its releases cannot be
  removed.
- No name of the repository, artifact or package uses the Mule or MuleSoft marks.
