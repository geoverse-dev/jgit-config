package dev.geoverse.jgitconfig;

/** Host must quiesce external writers before activation and release them in finished. */
public interface ConfigurationLifecycle {
    record Context(String previousCommit, String targetCommit, String operation) {}
    record AuditEvent(java.time.Instant timestamp, String action, String revision, String outcome) {}
    default ValidationReport validateSnapshot(ConfigurationSnapshot snapshot) throws Exception { return ValidationReport.valid(); }
    default ValidationReport validateCandidate(ConfigurationSnapshot snapshot) throws Exception { return validateSnapshot(snapshot); }
    /** Host persists authenticated user and this metadata outside the versioned tree. */
    default void audit(AuditEvent event) throws Exception {}
    default void beforeActivation(Context context) throws Exception {}
    default void validate(Context context) throws Exception {}
    default void afterActivation(Context context) throws Exception {}
    /** Must complete synchronously; success is recorded only after this hook returns. */
    default void verifyActivation(Context context) throws Exception {}
    default void onRollback(Context context) throws Exception {}
    default void verifyRollback(Context context) throws Exception {}
    default void finished(Context context) throws Exception {}
}
