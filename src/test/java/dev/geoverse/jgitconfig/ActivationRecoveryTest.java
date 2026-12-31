package dev.geoverse.jgitconfig;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActivationRecoveryTest {
    @TempDir Path temporary;
    private static final GitConfig.Identity ID=new GitConfig.Identity("Test","test@example.org");
    private GitConfig initialized(ConfigurationLifecycle lifecycle) throws Exception {
        var config=GitConfig.initialize(temporary,ConfigurationPolicy.defaults(),lifecycle);
        Files.writeString(temporary.resolve("catalog.xml"),"old");config.commit("old",ID);
        return config;
    }
    private String newer(GitConfig config) throws Exception {
        Files.writeString(temporary.resolve("catalog.xml"),"new");return config.commit("new",ID).id();
    }

    @Test void verificationRunsBeforeTheRestoreCommitAndPersistsItsResult() throws Exception {
        var calls=new ArrayList<String>();
        try(var config=initialized(new ConfigurationLifecycle(){
            public void afterActivation(Context c){calls.add("reload");}
            public void verifyActivation(Context c){calls.add("verify");}
            public void finished(Context c){calls.add("finished");}
        })) {
            String old=config.info().commit();newer(config);config.restore(old,"restore",ID);
            assertEquals(List.of("reload","verify","finished"),calls);
            assertEquals(ActivationState.Phase.VERIFIED,config.activationState().phase());
            assertEquals(config.info().commit(),config.activationState().resultCommit());
            assertEquals(old,config.activationState().targetCommit());
        }
        try(var reopened=GitConfig.open(temporary,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
            assertEquals(ActivationState.Phase.VERIFIED,reopened.activationState().phase());
        }
    }

    @Test void failedVerificationRestoresThePreviousTreeAndVerifiesRecovery() throws Exception {
        var calls=new ArrayList<String>();
        try(var config=initialized(new ConfigurationLifecycle(){
            public void verifyActivation(Context c) throws Exception {throw new IOException("injected verification failure");}
            public void onRollback(Context c){calls.add("rollback reload");}
            public void verifyRollback(Context c){calls.add("rollback verify");}
        })){
            String old=config.info().commit(),current=newer(config);
            assertThrows(IOException.class,()->config.restore(old,"restore",ID));
            assertEquals(current,config.info().commit());assertEquals("new",Files.readString(temporary.resolve("catalog.xml")));
            assertTrue(config.status().clean());assertEquals(ActivationState.Phase.RECOVERED,config.activationState().phase());
            assertEquals(List.of("rollback reload","rollback verify"),calls);
        }
    }

    @Test void failedCompensationBlocksFurtherWritesAcrossReopen() throws Exception {
        try(var config=initialized(new ConfigurationLifecycle(){
            public void afterActivation(Context c) throws Exception {throw new IOException("injected reload failure");}
            public void verifyRollback(Context c) throws Exception {throw new IOException("injected recovery verification failure");}
        })){
            String old=config.info().commit();newer(config);
            assertThrows(IOException.class,()->config.restore(old,"restore",ID));
            assertEquals(ActivationState.Phase.RECOVERY_REQUIRED,config.activationState().phase());
        }
        try(var config=GitConfig.open(temporary,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
            assertThrows(IOException.class,()->config.commit("blocked",ID));
            assertThrows(IOException.class,()->config.createBranch("blocked","HEAD"));
            assertThrows(IOException.class,()->config.createVersion("blocked","HEAD"));
            assertThrows(IOException.class,config::discardChanges);
        }
    }

    @Test void interruptedOrInvalidJournalNeverPermitsMutation() throws Exception {
        try(var config=initialized(new ConfigurationLifecycle(){})){
            Path journal=temporary.resolve(".git/gitconfig-activation.properties");
            Files.writeString(journal,"phase=VERIFYING\nupdated=2026-12-31T00:00:00Z\n");
            assertTrue(config.activationState().requiresRecovery());
            assertThrows(IOException.class,()->config.commit("blocked",ID));
            Files.writeString(journal,"phase=INVALID\nupdated=bad\n");
            assertThrows(IOException.class,config::activationState);
            Files.writeString(journal,"x".repeat(17000));assertThrows(IOException.class,config::activationState);
            Files.delete(journal);Files.createSymbolicLink(journal,temporary.resolve("catalog.xml"));
            assertThrows(IOException.class,config::activationState);
        }
    }

    @Test void rejectedPreflightDoesNotChangeTheCatalog() throws Exception {
        try(var config=initialized(new ConfigurationLifecycle(){public void beforeActivation(Context c) throws Exception {throw new IOException("preflight");}})){
            String old=config.info().commit(),current=newer(config);
            assertThrows(IOException.class,()->config.restore(old,"restore",ID));
            assertEquals(current,config.info().commit());assertEquals(ActivationState.Phase.FAILED,config.activationState().phase());
            assertFalse(config.activationState().requiresRecovery());
        }
    }

    @Test void fastForwardAndCompensationRecordOnlyVerifiedHostNormalization() throws Exception {
        var normalize=new java.util.concurrent.atomic.AtomicBoolean();var fail=new java.util.concurrent.atomic.AtomicBoolean();
        try(var config=initialized(new ConfigurationLifecycle(){
            public void afterActivation(Context c)throws Exception{if(normalize.get())Files.writeString(temporary.resolve("host.xml"),"target normalization");}
            public void verifyActivation(Context c)throws Exception{if(fail.get())throw new IOException("injected verification failure");}
            public void onRollback(Context c)throws Exception{Files.writeString(temporary.resolve("recovered.xml"),"recovered normalization");}
        })){
            String old=config.info().commit(),newer=newer(config);config.createBranch("old",old);config.activateBranch("old");normalize.set(true);
            config.fastForward(newer,ID);assertTrue(config.status().clean());assertTrue(config.history("HEAD",1).get(0).message().contains("normalization"));
            String stable=config.info().commit();config.createBranch("return",old);fail.set(true);
            assertThrows(IOException.class,()->config.restore(old,"failed restore",ID));
            assertEquals(ActivationState.Phase.RECOVERED,config.activationState().phase());assertTrue(config.status().clean());
            assertEquals(stable,config.history("HEAD",2).get(1).id());assertTrue(Files.exists(temporary.resolve("recovered.xml")));
            assertEquals(config.info().commit(),config.activationState().resultCommit());
        }
    }
}
