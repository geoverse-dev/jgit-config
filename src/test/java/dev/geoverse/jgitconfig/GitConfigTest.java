package dev.geoverse.jgitconfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class GitConfigTest {
 @TempDir Path root;
 static final GitConfig.Identity AUTHOR=new GitConfig.Identity("Test","test@example.org");
 @Test void versionAndRestore() throws Exception {
  try(var c=GitConfig.initialize(root,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
   Files.writeString(root.resolve("config.xml"),"one");String first=c.commit("first",AUTHOR).id();c.createVersion("v1",first);c.createBranch("experiment",first);
   Files.writeString(root.resolve("config.xml"),"two");Files.writeString(root.resolve("new.xml"),"new");c.commit("second",AUTHOR);
   assertTrue(c.diff(first,"HEAD").contains("two"));c.restore("v1","restore",AUTHOR);assertEquals("one",Files.readString(root.resolve("config.xml")));assertFalse(Files.exists(root.resolve("new.xml")));assertEquals(3,c.history("HEAD",10).size());assertEquals("main",c.info().branch());assertTrue(c.status().clean());c.activateBranch("experiment");assertEquals(first,c.info().commit());
  }
 }
 @Test void failedActivationRecovers() throws Exception {
  var hooks=new ConfigurationLifecycle(){public void afterActivation(Context ctx)throws Exception{throw new Exception("reload failed");}};
  try(var c=GitConfig.initialize(root,ConfigurationPolicy.defaults(),hooks)){
   Files.writeString(root.resolve("config"),"one");String first=c.commit("first",AUTHOR).id();c.createBranch("old",first);Files.writeString(root.resolve("config"),"two");String second=c.commit("second",AUTHOR).id();assertThrows(Exception.class,()->c.activateBranch("old"));assertEquals(second,c.info().commit());assertEquals("main",c.info().branch());assertEquals("two",Files.readString(root.resolve("config")));assertEquals(first,c.branches().stream().filter(b->b.name().equals("old")).findFirst().orElseThrow().id());
  }
 }
 @Test void restoreCommitsHostChangesProducedAfterActivation() throws Exception {
  var hooks=new ConfigurationLifecycle(){public void afterActivation(Context ctx)throws Exception{Files.writeString(root.resolve("host.xml"),"reloaded");}};
  try(var c=GitConfig.initialize(root,ConfigurationPolicy.defaults(),hooks)){
   Files.writeString(root.resolve("config"),"one");Files.writeString(root.resolve("host.xml"),"initial");String first=c.commit("first",AUTHOR).id();
   Files.writeString(root.resolve("config"),"two");c.commit("second",AUTHOR);
   c.restore(first,"restore",AUTHOR);
   assertTrue(c.status().clean());assertEquals("reloaded",Files.readString(root.resolve("host.xml")));assertEquals("reloaded",new String(c.readFile("HEAD","host.xml")));
  }
 }
 @Test void exclusionsAndDirtyGuard() throws Exception {
  try(var c=GitConfig.initialize(root,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
   Files.writeString(root.resolve("secret.pem"),"secret");Files.writeString(root.resolve("config"),"one");String first=c.commit("first",AUTHOR).id();assertFalse(c.files(first).stream().anyMatch(f->f.path().equals("secret.pem")));Files.writeString(root.resolve("config"),"two");assertThrows(Exception.class,()->c.checkout(first));
   Files.writeString(root.resolve(".gitignore"),"!*.pem\n");assertThrows(Exception.class,()->c.commit("unsafe",AUTHOR));
  }
 }
}
