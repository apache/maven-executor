<!---
 Licensed to the Apache Software Foundation (ASF) under one or more
 contributor license agreements.  See the NOTICE file distributed with
 this work for additional information regarding copyright ownership.
 The ASF licenses this file to You under the Apache License, Version 2.0
 (the "License"); you may not use this file except in compliance with
 the License.  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.
-->
Maven Executor
==============

[![Apache License, Version 2.0, January 2004](https://img.shields.io/github/license/apache/maven-executor.svg?label=License)][license]
[![Maven Central](https://img.shields.io/maven-central/v/org.apache.maven.executor/maven-executor.svg?label=Maven%20Central)](https://search.maven.org/artifact/org.apache.maven.executor/maven-executor)
[![Reproducible Builds](https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/jvm-repo-rebuild/reproducible-central/master/content/org/apache/maven/executor/badge.json)](https://github.com/jvm-repo-rebuild/reproducible-central/blob/master/content/org/apache/maven/executor/README.md)

The Executor suite provides means to execute Maven 3 and Maven 4 programmatically,
usually as part of some "integration builds" suite for some plugin or extensions,
or Maven itself. It is meant to replace [maven-invoker](https://github.com/apache/maven-invoker/) and [maven-verifier](https://github.com/apache/maven-verifier/).

The dependency-less artifact `maven-executor` provides API and two executor
implementations out of the box: "forked" and "embedded". There are more providers in 
`providers/` sub-projects. In total, below is list of supported executors:
* `forked` OOTB with `maven-executor`
* `embedded` OOTB with `maven-executor`
* `docker-exe` uses Docker CLI and runs [Apache Maven Docker Image](https://hub.docker.com/_/maven)
* `testcontainers` uses Docker via TestContainers and runs [Apache Maven Docker Image](https://hub.docker.com/_/maven)

Versions and Branches
---------------------

Maven Executor 1.x line contains **only** the executor components extracted from Maven 4.0.0-RC, needed to run Maven ITs.
Maven Executor 2.x line will add extra features a top of executors, like a Maven plugin.

Development should happen against **main** branch. In case of need, improvements may be
back-ported to `executor-1.x` branch, to release patch releases, but in general, the
2.x line is under development.

Contributing
------------

You have found a bug, or you have an idea for a cool new feature? Contributing
code is a great way to give something back to the open source community. Before
you dig right into the code, there are a few guidelines that we need
contributors to follow so that we can have a chance of keeping on top of
things.

Getting Started
---------------

+ Make sure you have a [GitHub account](https://github.com/signup/free).
+ If you're planning to implement a new feature, it makes sense to discuss your changes
  on the [dev list][ml-list] first.
  This way you can make sure you're not wasting your time on something that isn't
  considered to be in Apache Maven's scope.
+ Submit a ticket for your issue, assuming one does not already exist.
  + Clearly describe the issue, including steps to reproduce when it is a bug.
  + Make sure you fill in the earliest version that you know has the issue.
+ Fork the repository on GitHub.

Making and Submitting Changes
--------------

We accept Pull Requests via GitHub. The [developer mailing list][ml-list] is the
main channel of communication for contributors.  
There are some guidelines which will make applying PRs easier for us:
+ Create a topic branch from where you want to base your work (this is usually the master branch).
  Push your changes to a topic branch in your fork of the repository.
+ Make commits of logical units.
+ Respect the original code style: by using the same [codestyle][code-style],
  patches should only highlight the actual difference, not being disturbed by any formatting issues:
  + Only use spaces for indentation.
  + Create minimal diffs - disable on save actions like reformat source code or organize imports.
    If you feel the source code should be reformatted, create a separate PR for this change.
  + Check for unnecessary whitespace with `git diff --check` before committing.
+ Make sure you have added the necessary tests (JUnit/IT) for your changes.
+ Run all the tests with `mvn -Prun-its verify` to assure nothing else was accidentally broken.
+ Submit a pull request to the repository in the Apache organization.

If you plan to contribute on a regular basis, please consider filing a [contributor license agreement][cla].

Building
--------------------
This project requires **JDK21** (matching the CI configuration in `Jenkinsfile`) and Apache Maven.
Because this is a multi-module reactor project where modules such as `docker-exe` depend on `org.apache.maven.executor` (including its `module-info.java`), running standalone `mvn compile` may fail with `module not found : org.apache.maven.executor`. Run the full reactor build from the repository root instead:
```sh
# Compile and run unit tests across all modules
mvn test

# Run the full build and integration tests
mvn -Prun-its verify
```

Additional Resources
--------------------

+ [Contributing patches](https://maven.apache.org/guides/development/guide-maven-development.html#Creating_and_submitting_a_patch)
+ [Contributor License Agreement][cla]
+ [Apache Maven Bluesky Account](https://bsky.app/profile/maven.apache.org)
+ [Apache Maven Mastodon Account](https://mastodon.social/deck/@ASFMavenProject@fosstodon.org)

[license]: https://www.apache.org/licenses/LICENSE-2.0
[build]: https://ci-maven.apache.org/job/Maven/job/maven-box/job/maven-executor/
[test-results]: https://ci-maven.apache.org/job/Maven/job/maven-box/job/maven-executor/job/master/lastCompletedBuild/testReport/
[ml-list]: https://maven.apache.org/mailing-lists.html
[code-style]: https://maven.apache.org/developers/conventions/code.html
[cla]: https://www.apache.org/licenses/#clas
