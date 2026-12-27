## Artifact Deployer plugin

[![GitHub release](https://img.shields.io/github/release/jenkinsci/artifactdeployer-plugin.svg?label=release)](https://github.com/jenkinsci/artifactdeployer-plugin/releases/latest)
[![Jenkins Plugin Installs](https://img.shields.io/jenkins/plugin/i/artifactdeployer.svg?color=blue)](https://plugins.jenkins.io/artifactdeployer)
[![Build Status](https://ci.jenkins.io/buildStatus/icon?job=Plugins%2Fartifactdeployer-plugin%2Fmaster)](https://ci.jenkins.io/job/Plugins/job/artifactdeployer-plugin/job/master/)
[![GitHub license](https://img.shields.io/github/license/jenkinsci/artifactdeployer-plugin.svg)](https://github.com/jenkinsci/artifactdeployer-plugin/blob/master/LICENSE.txt)

<a href="https://jenkins.io">
    <img width="400" src="https://www.jenkins.io/images/jenkins-logo-title-dark.svg" alt="Jenkins logo"> 
</a>

Deploy build artifacts from the workspace to a file location outside of `JENKINS_HOME`,
such as a shared network drive or NFS mount.

## Table of Contents

- [Why use it](#why-use-it)
- [Features](#features)
- [Requirements](#requirements)
- [Usage](#usage)
- [Limitations](#limitations)
- [Related plugins](#related-plugins)
- [Reporting issues](#reporting-issues)
- [Contributing](#contributing)
- [Changelog](#changelog)
- [License](#license)

## Why use it

By default, Jenkins archives build artifacts inside the `JENKINS_HOME` directory,
next to job configuration and build records.
Mixing configuration with build outputs makes `JENKINS_HOME` larger and harder to back up and manage,
and the location of archived artifacts cannot be changed.

Artifact Deployer is an alternative to the built-in **Archive the artifacts** post-build action.
It copies the files you select to a directory you choose, keeps links to them on the build and job pages,
and can delete them again when the build is deleted.

## Features

- Deploy artifacts selected with Ant-style include and exclude patterns
- Deploy to any directory reachable from the build node, for example `/nfs/build/deploy/${BUILD_ID}`
- Use build variables such as `${BUILD_ID}` in includes, excludes, basedir and remote location
- Define several deployment entries in one step, each with its own source and destination
- Links to deployed artifacts on the build page and to the last successful deployment on the job page
- Optionally clean the remote directory before deploying
- Optionally delete deployed artifacts when the build is deleted
- Optionally fail the build when no files match
- Works with Freestyle and Matrix (multi-configuration) projects

## Requirements

- Jenkins 2.568.3 or newer
- Java 21 or newer

## Usage

The plugin adds two steps to job configuration:

| Step | Where | Job types |
|------|-------|-----------|
| **[ArtifactDeployer] - Deploy the artifacts from build workspace to remote locations** | Post-build Actions | Freestyle, Matrix |
| **[ArtifactDeployer] - Deploy the artifacts from build workspace to remote locations** | Build Steps | Freestyle |

Use the post-build action in most cases.
Use the build step when artifacts must be deployed before later build steps run.

Each deployment entry selects files from the workspace and copies them to a remote location.
Add more entries to deploy different files to different places in one step.

![Artifact Deployer post-build action with one deployment entry and its advanced options](docs/images/configuration.png)

### Options

| Option | Description |
|--------|-------------|
| Artifacts to deploy | Ant-style include pattern, for example `module/dist/**/*.zip` |
| Basedir | Directory the include pattern is resolved from. Defaults to the workspace; relative paths are resolved against the workspace |
| Remote File Location | Destination directory. Build variables are expanded, for example `/nfs/build/deploy/${BUILD_ID}` |
| Excludes | Ant-style exclude pattern, for example `foo/bar/**/*` |
| Flatten | Ignore the source directory structure and copy all files into the destination directory |
| Fail build if there are no files to deploy | Mark the build as failed when the include pattern matches nothing |
| Clean-up remote directory before deployment | Delete the contents of the destination directory before copying. Requires an absolute Remote File Location that is not the root of a file system |
| Delete remote artifacts when the build is deleted | Remove the deployed files when Jenkins deletes the build, except the ones a later build of the job deployed to the same path. Safest with a separate directory for each build, for example with `${BUILD_ID}` |
| Deploy even if the build is failed | Post-build action only: deploy even when the build result is worse than unstable |

### Deployed artifacts

After a build, the build page links to the files it deployed:

![Build page with the Deployed Build Artifacts link](docs/images/build-page.png)

The **Deployed Build Artifacts** page lists each file with its remote path and a download link:

![Deployed Artifacts page listing three files with download links](docs/images/deployed-artifacts.png)

The job page links to the artifacts of the last successful build:

![Job page with the Last Successful Deployed Artifacts link](docs/images/job-page.png)

## Limitations

- Only file system deployment is supported (no FTP, SSH or HTTP upload)
- Pipeline jobs are not supported
- The remote location must be writable by the Jenkins process on the build node
- To download deployed artifacts from the Jenkins UI, the remote location must also be readable from the Jenkins controller

## Related plugins

- [Copy Artifact](https://plugins.jenkins.io/copyartifact/) copies artifacts from other builds into a workspace
- [Publish Over SSH](https://plugins.jenkins.io/publish-over-ssh/) and [Publish Over FTP](https://plugins.jenkins.io/publish-over-ftp/) upload files to remote servers
- [Artifact Manager on S3](https://plugins.jenkins.io/artifact-manager-s3/) stores archived artifacts in Amazon S3

## Reporting issues

Report bugs and feature requests in [GitHub issues](https://github.com/jenkinsci/artifactdeployer-plugin/issues).
Report security vulnerabilities through the [Jenkins security process](https://www.jenkins.io/security/reporting/), not in public issues.

## Contributing

Contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) to build and test the plugin locally.

This plugin has one active maintainer and is not up for adoption.
Co-maintainers are welcome: open a pull request or start a discussion if you want to help with fixes, tests or documentation.

### Changelog

See [CHANGELOG.md](CHANGELOG.md).

### License

[MIT](LICENSE.txt)
