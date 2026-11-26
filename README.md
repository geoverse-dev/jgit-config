# jgit-config

Git-backed configuration lifecycle management for Java applications. An independent library built on Eclipse JGit, not affiliated with Eclipse. Designed as the foundation for GeoServer GitConfig and other filesystem-based configuration managers.

## Build

Java 17+, Maven 3.9+. Run `mvn clean verify`. Install locally with `mvn install`.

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
    config.createVersion("v1", "HEAD");
    config.createBranch("experiment", "HEAD");
    config.activateBranch("experiment");
}
```

The working tree is the application's actual configuration directory. No UI, HTTP server or framework dependency is required. See [specification](docs/SPECIFICATION.md), [security](docs/SECURITY.md), [GeoServer integration](docs/GEOSERVER.md), and [agent instructions](AGENTS.md).

**Kickoff status:** source implementation and tests supplied; Maven/JGit were unavailable in the authoring environment, so compilation and tests remain unverified. Do not deploy to production before CI passes and recovery/security integration is reviewed. License selection and upstream reuse authorization remain owner decisions.
