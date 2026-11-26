# Integration example

See the README for initialization. For an existing repository use `GitConfig.open(path, policy, lifecycle)`. For GeoServer, provide a lifecycle adapter that quiesces catalog writes, validates/reloads the catalog and releases locks in `finished`. See docs/GEOSERVER.md. The default no-op lifecycle is appropriate only for offline configuration directories.
