# Release

How a version of the connector reaches Maven Central (`com.tenavu:tenavu-circuit-breaker-connector`), and what
the repository owner sets up once. Both workflows run only while the repository variables below are `true`;
they are since 2026-12-16, and 2.1.0 was the first version published.

## The flow

1. Commits to `main` follow Conventional Commits. `main` keeps the next version as `X.Y.Z-SNAPSHOT`
   in `pom.xml`; nobody edits that version by hand.
2. [release-please](https://github.com/googleapis/release-please) (workflow `release-please.yml`, Maven
   strategy, no custom configuration beyond `release-please-config.json`) keeps one release pull
   request open: it removes `-SNAPSHOT` from the version of every `pom.xml` of the repository and writes
   `CHANGELOG.md`. A `Release-As: X.Y.Z` line as the last paragraph of a squash message forces a version.
3. On that pull request CI runs the build, the JUnit tests and `actionlint`.
4. Merging it makes release-please create the tag `vX.Y.Z` and the GitHub release, then open a pull
   request that returns `main` to the next `-SNAPSHOT`.
5. The tag starts `release.yml`:
   - `gate`: the tag equals the version of the pom, has no `-SNAPSHOT`, is on `main`, and the checks
     required on `main` are green on that very commit;
   - `publish`: in the environment `maven-central` (its reviewer approves), `mvn -Prelease deploy
     -DskipTests` signs and uploads to the Central Portal and waits until it is valid. The version stops
     there: the owner opens [Deployments](https://central.sonatype.com/publishing/deployments), looks at the
     files and presses Publish, or Drop. The job then looks for the version on `repo.maven.apache.org`
     for 20 minutes, and only warns when it is not there yet.

By then the tag and the GitHub release exist. After a Drop, running the workflow again uploads the same
commit; a fix in the code needs a new version, because the tag does not move. So look at the local build
before merging the release pull request.

A version on Maven Central cannot be removed or replaced. A mistake is fixed by a new version.

Locally, nothing needs a credential: `mvn clean verify` is the test;
`mvn clean verify -Prelease -Dgpg.skip -DskipTests` builds the files Central asks for (jar,
`mule-plugin` jar, sources, javadoc, pom) in `target/`. Do not run `deploy` locally.

## One-time setup (owner)

None of this is done by a pull request. Steps 1 and 2 are the family's, shared with the other connectors. State on 2026-12-16 is in the last column.

| # | Step | State |
|---|---|---|
| 1 | Namespace `com.tenavu` verified in the [Central Portal](https://central.sonatype.com) (a DNS TXT record on `tenavu.com`), and a user token | token in the vault `tenavu` (expires 2027-12-02); verification is shown only by the Portal |
| 2 | Signing key, its public part on a keyserver Central reads (`keyserver.ubuntu.com`, `keys.openpgp.org` or `pgp.mit.edu`) | done: RSA 4096, no expiry, on `keyserver.ubuntu.com`; private key, passphrase and revocation certificate in the vault |
| 3 | Release App `tenavu-logger-release` (shared by the family), App ID 6089991, installed on this repository: Contents, Pull requests and Issues read and write, no webhook | done |
| 4 | Environment `release-please`: variable `RELEASE_APP_CLIENT_ID`, secret `RELEASE_APP_PRIVATE_KEY` | done (2026-12-15) |
| 5 | Ruleset `tags: v*`: only the App creates the tags, nobody moves or deletes one | done (2026-12-15) |
| 6 | Environment `maven-central` with a reviewer, and its four secrets | done, with branch policy `main` and tag policy `v*` |
| 7 | SNAPSHOTs enabled for the namespace in the Portal, a branch policy `main` on `maven-central`, and the variable `MAVEN_SNAPSHOT_PUBLISH` | done: first SNAPSHOT published and resolved on 2026-12-15 |
| 8 | The two switches | done (2026-12-16): the owner released 2.1.0 before the CloudHub test with the tenavu connectors together, which stays to be done |

A pull request or a tag made with `GITHUB_TOKEN` starts no workflow, which is why release-please needs the App.

Steps 4 and 6, with the values read from the vault so that none is typed or printed (the `set -o pipefail` stops the secret from being set empty when `op read` fails):

```bash
gh api -X PUT repos/tenavu/tenavu-circuit-breaker/environments/release-please \
  -F 'deployment_branch_policy[protected_branches]=false' -F 'deployment_branch_policy[custom_branch_policies]=true'
gh api -X POST repos/tenavu/tenavu-circuit-breaker/environments/release-please/deployment-branch-policies -f name=main -f type=branch
gh variable set RELEASE_APP_CLIENT_ID --env release-please -R tenavu/tenavu-circuit-breaker   # Client ID of tenavu-logger-release
set -o pipefail; op read 'op://tenavu/GitHub App - tenavu-logger-release/tenavu-logger-release.2026-12-06.private-key.pem' | gh secret set RELEASE_APP_PRIVATE_KEY --env release-please -R tenavu/tenavu-circuit-breaker
```

```bash
gh api -X PUT repos/tenavu/tenavu-circuit-breaker/environments/maven-central \
  -F 'reviewers[][type]=User' -F 'reviewers[][id]=<owner user id>' \
  -F 'deployment_branch_policy[protected_branches]=false' -F 'deployment_branch_policy[custom_branch_policies]=true'
gh api -X POST repos/tenavu/tenavu-circuit-breaker/environments/maven-central/deployment-branch-policies -f name='v*' -f type=tag
# CENTRAL_USERNAME, CENTRAL_PASSWORD, GPG_PRIVATE_KEY and GPG_PASSPHRASE: `op read ... | gh secret set <NAME> --env maven-central -R tenavu/tenavu-circuit-breaker`, one for each, from the items of the vault
```

Step 8, when everything above is done and the version is final (done on 2026-12-16):

```bash
gh variable set RELEASE_PLEASE_ENABLED --body true -R tenavu/tenavu-circuit-breaker
gh variable set MAVEN_CENTRAL_PUBLISH --body true -R tenavu/tenavu-circuit-breaker
```

`RELEASE_PLEASE_ENABLED` alone is safe to turn on first: at the next push to `main` it opens the release
pull request, to read, and publishes nothing. Setting the variable starts no run.

Do not merge the release pull request before every step above is done and `MAVEN_CENTRAL_PUBLISH` is
`true`: the merge makes the tag, which nobody can move, and GitHub would announce a version that Maven
Central does not have.

## Trying the path with a SNAPSHOT

`snapshot.yml` publishes the SNAPSHOT of `main` to the Central Portal's snapshot repository
(`https://central.sonatype.com/repository/maven-snapshots/`), by hand, to prove the token, the
signing key, the bundle and the upload before the first version, which cannot be taken back. It is not
Maven Central itself and the next SNAPSHOT replaces it. The retention is not stated in the Portal's
documentation we read: do not count on an old one.

1. In the Portal, open the namespaces page and, in the menu of `com.tenavu`, choose "Enable SNAPSHOTs".
2. Create the environment `maven-central` and its four secrets (step 6 above), and add a branch policy
   for `main` to it: `gh api -X POST repos/tenavu/tenavu-circuit-breaker/environments/maven-central/deployment-branch-policies -f name=main -f type=branch`.
3. `gh variable set MAVEN_SNAPSHOT_PUBLISH --body true -R tenavu/tenavu-circuit-breaker`, then run the workflow
   (Actions, snapshot, Run workflow on `main`) and approve the environment.
4. Resolve it from another project with the repository declared for snapshots only:

   ```xml
   <repository>
     <id>central-snapshots</id>
     <url>https://central.sonatype.com/repository/maven-snapshots/</url>
     <releases><enabled>false</enabled></releases>
     <snapshots><enabled>true</enabled></snapshots>
   </repository>
   ```

The signature of a SNAPSHOT is not required by the Portal; what proves the signing step is a release,
or `gpg --verify` of the `.asc` files that `mvn -Prelease verify` writes next to the jars.
