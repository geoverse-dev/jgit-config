# Origin and migration

Based on the project author's earlier geoserver-gitconfig implementation (commit f20bb97b7328f3410cda6e2d4837a72628503a36). Its GitService provided singleton/property-based clone/open, branch listing, history, file browsing, checkout and branch comparison. This implementation reworks those operations into an instance-based API, adds policy and lifecycle operations, and removes Wicket/Jetty and credential-in-URL handling. Original UI and properties are intentionally not included. The project is distributed under the Apache License 2.0.
