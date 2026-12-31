package dev.geoverse.jgitconfig;

/** Host must quiesce external writers before activation and release them in finished. */
public interface ConfigurationLifecycle {
    record Context(String previousCommit, String targetCommit, String operation) {}
    default void beforeActivation(Context context) throws Exception {}
    default void validate(Context context) throws Exception {}
    default void afterActivation(Context context) throws Exception {}
    /** Must complete synchronously; success is recorded only after this hook returns. */
    default void verifyActivation(Context context) throws Exception {}
    default void onRollback(Context context) throws Exception {}
    default void verifyRollback(Context context) throws Exception {}
    default void finished(Context context) throws Exception {}
}
