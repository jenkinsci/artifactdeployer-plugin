# Contributing

Thanks for your interest in contributing to the Artifact Deployer plugin.

## How to contribute

- Open or find a [GitHub issue](https://github.com/jenkinsci/artifactdeployer-plugin/issues) describing the change
- Fork the repository and create a feature branch from `master`
- Keep each pull request focused on one change
- Add or update tests for the behaviour you change
- Run the full build locally before opening a pull request
- Write the pull request title in the imperative mood; it is used as the changelog entry

Report security vulnerabilities through the [Jenkins security process](https://www.jenkins.io/security/reporting/), not in public issues.

## Requirements

- Java 21 or newer
- Maven 3.9 or newer

## Build and test

Run the full build, including tests and static analysis:

```bash
mvn -ntp clean verify
```

Run the tests only:

```bash
mvn test
```

Run a single test class:

```bash
mvn test -Dtest=ArtifactDeployerBuilderTest
```

Start a local Jenkins with the plugin installed at http://localhost:8080/jenkins/:

```bash
mvn hpi:run
```

See the [Jenkins plugin development guide](https://www.jenkins.io/doc/developer/) for more.

## Code of Conduct

Follow the [Jenkins Code of Conduct](https://www.jenkins.io/project/conduct/) in all interactions.
