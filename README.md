# jgit-config

Git-backed configuration lifecycle management for Java applications. An independent library built on Eclipse JGit, not affiliated with Eclipse. Designed as the foundation for GeoServer GitConfig and other filesystem-based configuration managers.

## Build

Java 17+, Maven 3.9+. Run `mvn clean verify`. Install locally with `mvn install`.

The build enforces at least 85% line and branch coverage with JaCoCo. Repository-local
commands are available through `make test`, `make coverage`, `make verify`, and
`make clean`. Use `make release-verify` to additionally build the source and
Javadoc archives required by Maven Central without signing or publishing them.
The HTML report is generated at `target/site/jacoco/index.html`.

```xml
<dependency>
  <groupId>dev.geoverse</groupId>
  <artifactId>jgit-config</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

```java
try (var config = GitConfig.initialize(path, ConfigurationPolicy.defaults(),
        new ConfigurationLifecycle() {})) {
    config.commit("Initial configuration", new GitConfig.Identity("Admin", "admin@example.org"));
    config.discardChanges(); // discard eligible pending configuration changes
    config.createVersion("v1", "HEAD");
    config.createBranch("experiment", "HEAD");
    config.activateBranch("experiment");
}
```

The working tree is the application's actual configuration directory. No UI, HTTP server or framework dependency is required. See [specification](docs/SPECIFICATION.md), [security](docs/SECURITY.md), [GeoServer integration](docs/GEOSERVER.md), and [agent instructions](AGENTS.md).

The repository-local suite exercises lifecycle, history, safe discard and local bare-remote behavior. Production use still requires host-specific recovery and security integration review.

## Security and Operational Considerations

- Never commit passwords, credentials, tokens, private keys, or sensitive personal data to Git.
- Restrict access to configuration repositories and their history.
- Use trusted and appropriately secured remote Git repositories.
- Review configuration files before publishing or synchronizing repositories.
- Deleting a file from the current configuration does not remove it from Git history.
- Review the [security policy](SECURITY.md), [privacy information](PRIVACY.md), [support policy](SUPPORT.md), and [disclaimer](DISCLAIMER.md).

This software is provided "as is", without warranties or guarantees, subject to the terms of the Apache License 2.0. Users are responsible for evaluating its suitability, security, configuration, deployment, and regulatory compliance.

This software is not designed, tested, or certified for safety-critical or mission-critical applications.

To the extent permitted by applicable law, the authors and maintainers assume no liability for damages resulting from the use, misuse, modification, or integration of this software into other systems.
