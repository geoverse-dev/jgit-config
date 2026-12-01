# Privacy

`jgit-config` manages a caller-selected filesystem directory as a local Git working tree. It stores configuration content, Git history, branches, tags, commit messages, author names, author email addresses, and repository settings in that repository.

The library does not include telemetry, analytics, advertising, or automatic reporting to the maintainers. It communicates with an external Git service only when the embedding application explicitly invokes clone, fetch, pull, or push for a configured remote. Credentials are supplied by the host to JGit and are not intentionally written into repository URLs by this library.

Configuration files, history, commit metadata, credentials accidentally committed by users, and remote repositories may contain personal data or sensitive information. Removing a file from the current tree does not remove earlier copies from Git history.

Operators and embedding applications are responsible for access control, retention, deletion, remote configuration, lawful processing, and operation under applicable data-protection laws, including the GDPR where applicable. This project does not represent that a deployment is compliant with any regulation.
