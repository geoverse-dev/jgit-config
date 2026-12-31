package dev.geoverse.jgitconfig;

import org.eclipse.jgit.api.*;
import org.eclipse.jgit.lib.*;
import org.eclipse.jgit.revwalk.*;
import org.eclipse.jgit.treewalk.*;
import org.eclipse.jgit.diff.*;
import org.eclipse.jgit.transport.*;
import org.eclipse.jgit.dircache.*;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.time.Instant;

/** One instance per repository. Host coordinates other processes and external writers. */
public final class GitConfig implements AutoCloseable {
    private final Git git;
    private final Repository repo;
    private final Path root;
    private final ConfigurationPolicy policy;
    private final ConfigurationLifecycle lifecycle;
    private RemoteAccessPolicy remotePolicy;
    private boolean activating;
    private final ActivationJournal activationJournal;
    private static final int MAX_FILE = 16 * 1024 * 1024;
    private static final String BEGIN = "# BEGIN JGIT-CONFIG MANAGED", END = "# END JGIT-CONFIG MANAGED";
    public record RepositoryInfo(Path root, String branch, String commit) {}
    public record Change(String path, String kind) {}
    public record RevisionChange(String path, String kind) {}
    public record Commit(String id, String author, Instant date, String message) {}
    public record Revision(String name, String id) {}
    public record FileInfo(String path, boolean directory) {}
    public record Status(RepositoryInfo repository, List<Change> changes, boolean clean) {}
    public record Remote(String name, String url) {}
    public record RemoteState(String branch, String localCommit, String remoteCommit, int ahead, int behind) {}
    public record Identity(String name, String email) {}
    /** Operation-scoped secret. Callers must close it after use. Never serialize it. */
    public static final class Credentials implements AutoCloseable {
        private final String username;
        private final char[] password;
        private boolean closed;
        public Credentials(String username, char[] password) {
            this.username = Objects.requireNonNull(username);
            this.password = Objects.requireNonNull(password).clone();
        }
        public String username() { return username; }
        public synchronized char[] password() {
            if (closed) throw new IllegalStateException("Credentials have been closed");
            return password.clone();
        }
        @Override public synchronized void close() { Arrays.fill(password, '\0'); closed = true; }
        @Override public String toString() { return "Credentials[redacted]"; }
    }
    private GitConfig(Git git, ConfigurationPolicy policy, ConfigurationLifecycle lifecycle) throws IOException {
        this.git=git; this.repo=git.getRepository(); this.root=repo.getWorkTree().toPath().toRealPath(); this.policy=Objects.requireNonNull(policy); this.lifecycle=Objects.requireNonNull(lifecycle);
        this.activationJournal=new ActivationJournal(repo.getDirectory().toPath());
    }
    public static GitConfig open(Path path, ConfigurationPolicy policy, ConfigurationLifecycle lifecycle) throws Exception {
        Git git=Git.open(path.toFile()); try { GitConfig c=new GitConfig(git,policy,lifecycle); if(!c.root.equals(path.toRealPath())) throw new IOException("Expected repository root"); return c; } catch(Exception e){git.close();throw e;}
    }
    public static GitConfig initialize(Path path, ConfigurationPolicy policy, ConfigurationLifecycle lifecycle) throws Exception {
        Files.createDirectories(path); if(Files.exists(path.resolve(".git"))) throw new IOException("Repository already exists");
        Git git=Git.init().setDirectory(path.toFile()).setInitialBranch("main").call(); try {GitConfig c=new GitConfig(git,policy,lifecycle);c.updateIgnoreRules(List.of());return c;}catch(Exception e){git.close();throw e;}
    }
    private static void safeUrl(String url) throws Exception { URIish uri=new URIish(url); if(uri.getPass()!=null || (uri.getUser()!=null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())))) throw new IllegalArgumentException("Embedded credentials forbidden"); if(uri.getScheme()!=null && !Set.of("https","ssh","file").contains(uri.getScheme())) throw new IllegalArgumentException("Unsupported transport"); }
    @FunctionalInterface interface TransportAction<T> { T call() throws Exception; }
    static <T> T authenticated(TransportCommand<?,?> command, Credentials credentials, TransportAction<T> action) throws Exception {
        if (credentials == null) return action.call();
        char[] secret = credentials.password();
        UsernamePasswordCredentialsProvider provider = new UsernamePasswordCredentialsProvider(credentials.username(), secret);
        try { command.setCredentialsProvider(provider); return action.call(); }
        finally { provider.clear(); Arrays.fill(secret, '\0'); }
    }
    public static GitConfig cloneRepository(String url, Path path, ConfigurationPolicy policy, ConfigurationLifecycle lifecycle, Credentials credentials) throws Exception {
        safeUrl(url); CloneCommand command=Git.cloneRepository().setURI(url).setDirectory(path.toFile()).setNoCheckout(true);
        Git git=authenticated(command,credentials,command::call);
        try {GitConfig c=new GitConfig(git,policy,lifecycle);String head=c.head();c.validateTree(head);git.reset().setMode(ResetCommand.ResetType.HARD).setRef(head).call();return c;}catch(Exception e){git.close();throw e;}
    }
    private String head() throws IOException {ObjectId id=repo.resolve("HEAD");return id==null?null:id.name();}
    private String resolve(String ref) throws IOException {ObjectId id=repo.resolve(ref+"^{commit}");if(id==null)throw new IOException("Unknown revision: "+ref);return id.name();}
    public synchronized RepositoryInfo info() throws IOException {return new RepositoryInfo(root,repo.getFullBranch()!=null&&repo.getFullBranch().startsWith("refs/heads/")?repo.getBranch():null,head());}
    public synchronized Status status() throws Exception {
        org.eclipse.jgit.api.Status s=git.status().call();List<Change> changes=new ArrayList<>();
        add(changes,s.getAdded(),"STAGED_ADD");add(changes,s.getChanged(),"STAGED_MODIFY");add(changes,s.getRemoved(),"STAGED_DELETE");add(changes,s.getModified(),"MODIFY");add(changes,s.getMissing(),"DELETE");add(changes,s.getUntracked(),"UNTRACKED");add(changes,s.getConflicting(),"CONFLICT");return new Status(info(),List.copyOf(changes),s.isClean());
    }
    private static void add(List<Change> out,Set<String> paths,String kind){paths.stream().sorted().forEach(p->out.add(new Change(p,kind)));}
    public synchronized List<Commit> history(String ref,int limit) throws Exception {if(limit<1||limit>10000)throw new IllegalArgumentException("limit");List<Commit> out=new ArrayList<>();if(head()==null)return out;for(RevCommit c:git.log().add(ObjectId.fromString(resolve(ref))).setMaxCount(limit).call())out.add(new Commit(c.name(),c.getAuthorIdent().getName(),Instant.ofEpochSecond(c.getCommitTime()),c.getFullMessage()));return List.copyOf(out);}
    private List<Revision> refs(List<Ref> refs) {return refs.stream().map(r->new Revision(Repository.shortenRefName(r.getName()),r.getObjectId().name())).toList();}
    public synchronized List<Revision> branches() throws Exception{return refs(git.branchList().call());}
    public synchronized List<Revision> versions() throws Exception{return refs(git.tagList().call());}
    public synchronized void createBranch(String name,String ref) throws Exception{String revision=resolve(ref);audited("CREATE_BRANCH",revision,()->{safeState();git.branchCreate().setName(name).setStartPoint(revision).call();return null;});}
    public synchronized void createVersion(String name,String ref) throws Exception{String revision=resolve(ref);audited("CREATE_VERSION",revision,()->{safeState();try(RevWalk w=new RevWalk(repo)){git.tag().setName(name).setObjectId(w.parseCommit(ObjectId.fromString(revision))).setAnnotated(false).call();}return null;});}
    private CanonicalTreeParser tree(String ref) throws Exception {try(RevWalk w=new RevWalk(repo);ObjectReader r=repo.newObjectReader()){CanonicalTreeParser p=new CanonicalTreeParser();p.reset(r,w.parseCommit(ObjectId.fromString(resolve(ref))).getTree());return p;}}
    public synchronized String diff(String from,String to) throws Exception {try(ByteArrayOutputStream out=new ByteArrayOutputStream();DiffFormatter f=new DiffFormatter(out)){f.setRepository(repo);f.format(tree(from),tree(to));return out.toString(java.nio.charset.StandardCharsets.UTF_8);}}
    public synchronized List<RevisionChange> revisionChanges(String ref) throws Exception {try(RevWalk walk=new RevWalk(repo);ObjectReader reader=repo.newObjectReader();DiffFormatter formatter=new DiffFormatter(DisabledOutputStream.INSTANCE)){RevCommit commit=walk.parseCommit(ObjectId.fromString(resolve(ref)));AbstractTreeIterator before=commit.getParentCount()==0?new EmptyTreeIterator():parser(reader,walk.parseCommit(commit.getParent(0).getId()).getTree());AbstractTreeIterator after=parser(reader,commit.getTree());formatter.setRepository(repo);return formatter.scan(before,after).stream().map(entry->new RevisionChange(entry.getChangeType()==DiffEntry.ChangeType.DELETE?entry.getOldPath():entry.getNewPath(),entry.getChangeType().name())).toList();}}
    public synchronized String revisionDiff(String ref) throws Exception {try(RevWalk walk=new RevWalk(repo);ObjectReader reader=repo.newObjectReader();ByteArrayOutputStream out=new ByteArrayOutputStream();DiffFormatter formatter=new DiffFormatter(out)){RevCommit commit=walk.parseCommit(ObjectId.fromString(resolve(ref)));AbstractTreeIterator before=commit.getParentCount()==0?new EmptyTreeIterator():parser(reader,walk.parseCommit(commit.getParent(0).getId()).getTree());AbstractTreeIterator after=parser(reader,commit.getTree());formatter.setRepository(repo);formatter.format(before,after);return out.toString(java.nio.charset.StandardCharsets.UTF_8);}}
    private static CanonicalTreeParser parser(ObjectReader reader,RevTree tree) throws IOException {CanonicalTreeParser parser=new CanonicalTreeParser();parser.reset(reader,tree);return parser;}
    public synchronized String workingDiff(boolean staged) throws Exception {try(ByteArrayOutputStream out=new ByteArrayOutputStream()){git.diff().setCached(staged).setOutputStream(out).call();return out.toString(java.nio.charset.StandardCharsets.UTF_8);}}
    public synchronized List<FileInfo> files(String ref) throws Exception {List<FileInfo> out=new ArrayList<>();try(TreeWalk w=new TreeWalk(repo)){w.addTree(tree(ref));w.setRecursive(true);while(w.next())out.add(new FileInfo(w.getPathString(),false));}return List.copyOf(out);}
    public synchronized byte[] readFile(String ref,String path) throws Exception {try(RevWalk r=new RevWalk(repo)){RevCommit c=r.parseCommit(ObjectId.fromString(resolve(ref)));try(TreeWalk w=TreeWalk.forPath(repo,path,c.getTree())){if(w==null||w.isSubtree())throw new IOException("Not a file");return repo.open(w.getObjectId(0),Constants.OBJ_BLOB).getBytes(MAX_FILE);}}}
    private void validateBlob(String path,FileMode mode,ObjectId id) throws Exception {if(policy.protectedPath(path)||!(mode.equals(FileMode.REGULAR_FILE)||mode.equals(FileMode.EXECUTABLE_FILE)))throw new IOException("Forbidden tracked path or mode: "+path);policy.validator().validate(path,repo.open(id,Constants.OBJ_BLOB).getBytes(MAX_FILE));}
    private void validateTree(String ref) throws Exception {if(ref==null)return;try(TreeWalk w=new TreeWalk(repo)){w.addTree(tree(ref));w.setRecursive(true);while(w.next())validateBlob(w.getPathString(),w.getFileMode(0),w.getObjectId(0));}}
    private void validateIndex() throws Exception {DirCache cache=repo.readDirCache();for(int i=0;i<cache.getEntryCount();i++){DirCacheEntry e=cache.getEntry(i);if(e.getStage()!=0)throw new IOException("Unmerged index");validateBlob(e.getPathString(),e.getFileMode(),e.getObjectId());}}
    public synchronized ActivationState activationState() throws IOException { return activationJournal.read(); }
    public synchronized ConfigurationSnapshot snapshot(String ref) throws Exception {
        String revision=resolve(ref);validateTree(revision);var content=new TreeMap<String,byte[]>();long size=0;
        for(var file:files(revision)){
            byte[] bytes=readFile(revision,file.path());size+=bytes.length;
            if(size>ConfigurationSnapshot.MAX_BYTES || content.size()>=20000)throw new IOException("Snapshot exceeds configured bounds");
            content.put(file.path(),bytes);
        }
        return new ConfigurationSnapshot(content);
    }
    public synchronized String parentRevision(String ref) throws Exception {
        try(var walk=new RevWalk(repo)){
            var commit=walk.parseCommit(ObjectId.fromString(resolve(ref)));
            return commit.getParentCount()==0?null:commit.getParent(0).name();
        }
    }
    public synchronized ConfigurationSnapshot candidateSnapshot() throws Exception {
        safeState();validateIndex();var paths=new TreeSet<String>();
        if(head()!=null)for(var file:files("HEAD"))paths.add(file.path());
        for(var change:status().changes())paths.add(change.path());
        var content=new TreeMap<String,byte[]>();long size=0;
        for(String path:paths){
            Path file=root.resolve(path).normalize();
            if(!file.startsWith(root) || policy.protectedPath(path))throw new ConfigurationFailure(ConfigurationFailure.Code.POLICY);
            for(Path parent=file;!parent.equals(root);parent=parent.getParent())if(Files.isSymbolicLink(parent))throw new ConfigurationFailure(ConfigurationFailure.Code.POLICY);
            if(!Files.exists(file))continue;
            if(!Files.isRegularFile(file) || Files.size(file)>MAX_FILE)throw new ConfigurationFailure(ConfigurationFailure.Code.POLICY);
            byte[] bytes=Files.readAllBytes(file);policy.validator().validate(path,bytes);size+=bytes.length;
            if(size>ConfigurationSnapshot.MAX_BYTES || content.size()>=20000)throw new IOException("Snapshot exceeds configured bounds");
            content.put(path,bytes);
        }
        return new ConfigurationSnapshot(content);
    }
    public synchronized ValidationReport validateCandidate() throws Exception {return lifecycle.validateCandidate(candidateSnapshot());}
    public synchronized ValidationReport validateRevision(String ref) throws Exception {return lifecycle.validateSnapshot(snapshot(ref));}
    public synchronized byte[] export(String ref) throws Exception {
        String revision=resolve(ref);
        return audited("EXPORT",revision,()->{var snapshot=snapshot(revision);lifecycle.validateSnapshot(snapshot).requireAccepted();return snapshot.zip();});
    }
    @FunctionalInterface private interface AuditedAction<T>{T run() throws Exception;}
    private <T> T audited(String action,String revision,AuditedAction<T> operation) throws Exception {
        lifecycle.audit(new ConfigurationLifecycle.AuditEvent(Instant.now(),action,revision,"STARTED"));
        try{
            T result=operation.run();
            String recorded=result instanceof Commit saved?saved.id():revision;
            lifecycle.audit(new ConfigurationLifecycle.AuditEvent(Instant.now(),action,recorded,"SUCCEEDED"));return result;
        }catch(Exception failure){
            try{lifecycle.audit(new ConfigurationLifecycle.AuditEvent(Instant.now(),action,revision,"FAILED"));}catch(Exception audit){failure.addSuppressed(audit);}
            throw failure;
        }
    }
    private void safeState() throws IOException {
        if(repo.getRepositoryState()!=RepositoryState.SAFE)throw new IOException("Repository operation in progress");
        if(!activating && activationJournal.read().requiresRecovery())throw new IOException("Previous activation requires operator recovery");
    }
    private void clean() throws Exception {safeState();if(!git.status().call().isClean())throw new ConfigurationFailure(ConfigurationFailure.Code.DIRTY);}
    public synchronized Commit commit(String message,Identity author) throws Exception {return audited("SAVE",head(),()->{validateCandidate().requireAccepted();return commit(message,author,false);});}
    private Commit commit(String message,Identity author,boolean allowEmpty) throws Exception {safeState();if(message.isBlank())throw new IllegalArgumentException("Empty message");if(info().branch()==null)throw new IOException("Detached HEAD");validateTree(head());org.eclipse.jgit.api.Status s=git.status().call();Set<String> paths=new HashSet<>(s.getUntracked());paths.addAll(s.getModified());paths.addAll(s.getAdded());paths.addAll(s.getChanged());for(String p:paths){if(policy.protectedPath(p))throw new IOException("Protected path: "+p);Path f=root.resolve(p);if(Files.isSymbolicLink(f))throw new IOException("Symlink: "+p);if(Files.isRegularFile(f)){if(Files.size(f)>MAX_FILE)throw new IOException("File too large: "+p);policy.validator().validate(p,Files.readAllBytes(f));}}git.add().addFilepattern(".").call();git.add().setUpdate(true).addFilepattern(".").call();validateIndex();RevCommit c=git.commit().setMessage(message).setAuthor(author.name(),author.email()).setCommitter(author.name(),author.email()).setAllowEmpty(allowEmpty).call();return new Commit(c.name(),author.name(),Instant.ofEpochSecond(c.getCommitTime()),message);}
    /** Discards eligible working-tree changes without deleting ignored or policy-protected files. */
    public synchronized void discardChanges() throws Exception {audited("DISCARD",head(),()->{discardInternal();return null;});}
    private void discardInternal() throws Exception {safeState();String current=head();if(current==null)throw new IOException("No recovery commit");org.eclipse.jgit.api.Status status=git.status().call();for(String p:status.getUntracked()){if(policy.protectedPath(p))throw new IOException("Protected untracked path: "+p);Path file=root.resolve(p).normalize();if(!file.startsWith(root)||Files.isSymbolicLink(file)||!Files.isRegularFile(file))throw new IOException("Unsafe untracked path: "+p);if(Files.size(file)>MAX_FILE)throw new IOException("File too large: "+p);policy.validator().validate(p,Files.readAllBytes(file));Files.delete(file);}git.reset().setMode(ResetCommand.ResetType.HARD).setRef(current).call();if(!git.status().call().isClean())throw new IOException("Working tree still has changes");}
    public synchronized void updateIgnoreRules(List<String> custom) throws Exception {audited("IGNORE_RULES",head(),()->{updateIgnoreInternal(custom);return null;});}
    private void updateIgnoreInternal(List<String> custom) throws Exception {safeState();Path file=root.resolve(".gitignore");if(Files.isSymbolicLink(file))throw new IOException("Symlink ignore file");for(String s:custom)if(s.contains("\n")||s.contains("\r")||s.equals(BEGIN)||s.equals(END))throw new IllegalArgumentException("Invalid rule");String text=String.join("\n",custom)+"\n"+BEGIN+"\n"+String.join("\n",policy.ignoreRules())+"\n"+END+"\n";Files.writeString(file,text);}
    public synchronized void activateBranch(String branch) throws Exception {String ref="refs/heads/"+branch;activate(resolve(ref),"checkout",()->git.checkout().setName(branch).call());}
    public synchronized void checkout(String ref) throws Exception {String id=resolve(ref);activate(id,"checkout",()->git.checkout().setName(id).call());}
    public synchronized void restore(String ref,String message,Identity author) throws Exception {String id=resolve(ref);if(info().branch()==null)throw new IOException("Detached HEAD");activate(id,"restore",()->{String branch=info().branch(); git.checkout().setName(id).call(); RefUpdate.Result linked=repo.updateRef(Constants.HEAD).link("refs/heads/"+branch); if(linked!=RefUpdate.Result.NEW && linked!=RefUpdate.Result.FORCED && linked!=RefUpdate.Result.NO_CHANGE) throw new IOException("Cannot restore branch link: "+linked);},()->commit(message,author,true),author);}
    @FunctionalInterface private interface Action {void run() throws Exception;}
    private void activate(String target,String operation,Action action) throws Exception {activate(target,operation,action,()->{});}
    private void activate(String target,String operation,Action action,Action finishActivation) throws Exception {
        activate(target,operation,action,finishActivation,null);
    }
    private void activate(String target,String operation,Action action,Action finishActivation,Identity recoveryIdentity) throws Exception {
        audited("ACTIVATE",target,()->{activateInternal(target,operation,action,finishActivation,recoveryIdentity);return null;});
    }
    private void activateInternal(String target,String operation,Action action,Action finishActivation,Identity recoveryIdentity) throws Exception {
        clean();String old=head(),branch=info().branch();
        if(old==null)throw new IOException("No recovery commit");
        validateTree(old);validateTree(target);
        ConfigurationLifecycle.Context ctx=new ConfigurationLifecycle.Context(old,target,operation);
        boolean started=false;Exception failure=null;
        activationJournal.write(ActivationState.Phase.PREPARING,ctx,old);
        activating=true;
        try {
            lifecycle.beforeActivation(ctx);clean();
            activationJournal.write(ActivationState.Phase.APPLYING,ctx,old);
            started=true;action.run();lifecycle.validate(ctx);lifecycle.afterActivation(ctx);
            activationJournal.write(ActivationState.Phase.VERIFYING,ctx,head());
            lifecycle.verifyActivation(ctx);finishActivation.run();
            activationJournal.write(ActivationState.Phase.VERIFIED,ctx,head());
        } catch(Exception error) {
            failure=error;
            if(started) {
                try {
                    activationJournal.write(ActivationState.Phase.RECOVERING,ctx,head());
                    if(branch!=null) {
                        git.reset().setMode(ResetCommand.ResetType.HARD).setRef(head()).call();
                        git.checkout().setName(branch).setForced(true).call();
                        git.reset().setMode(ResetCommand.ResetType.HARD).setRef(old).call();
                    } else git.checkout().setName(old).setForced(true).call();
                    discardChanges();
                    lifecycle.onRollback(ctx);lifecycle.verifyRollback(ctx);
                    if(recoveryIdentity!=null && !git.status().call().isClean())commit("Record verified recovery normalization",recoveryIdentity);
                    activationJournal.write(ActivationState.Phase.RECOVERED,ctx,head());
                } catch(Exception recovery) {
                    error.addSuppressed(recovery);
                    try{activationJournal.write(ActivationState.Phase.RECOVERY_REQUIRED,ctx,head());}
                    catch(Exception journalFailure){error.addSuppressed(journalFailure);}
                }
            } else activationJournal.write(ActivationState.Phase.FAILED,ctx,head());
            throw error;
        } finally {
            try{lifecycle.finished(ctx);}
            catch(Exception finished){
                activationJournal.write(ActivationState.Phase.RECOVERY_REQUIRED,ctx,head());
                if(failure!=null)failure.addSuppressed(finished);else throw finished;
            } finally {activating=false;}
        }
    }
    public synchronized void configureRemoteAccess(RemoteAccessPolicy access) { remotePolicy=Objects.requireNonNull(access); }
    private void remoteName(String name) { if(name==null || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))throw new IllegalArgumentException("Invalid remote name"); }
    public synchronized void addRemote(String name,String url) throws Exception {audited("CONFIGURE_REMOTE",head(),()->{safeState();remoteName(name);safeUrl(url);if(remotePolicy!=null)remotePolicy.check(url);git.remoteAdd().setName(name).setUri(new URIish(url)).call();return null;});}
    public synchronized List<Remote> remotes() throws Exception {List<Remote> out=new ArrayList<>();for(RemoteConfig r:git.remoteList().call())for(URIish u:r.getURIs())out.add(new Remote(r.getName(),u.setPass(null).setUser(null).toString().replaceFirst("[?#].*$","")));return List.copyOf(out);}
    private void checkRemote(String name) throws Exception {
        remoteName(name);
        RemoteConfig r=new RemoteConfig(repo.getConfig(),name);
        if(r.getURIs().isEmpty())throw new IOException("Unknown remote");
        if(remotePolicy!=null && (r.getURIs().size()!=1 || r.getPushURIs().size()>1))throw new SecurityException("Multiple remote destinations are not allowed");
        for(URIish u:r.getURIs()){safeUrl(u.toString());if(remotePolicy!=null)remotePolicy.check(u.toString());}
        for(URIish u:r.getPushURIs()){safeUrl(u.toString());if(remotePolicy!=null)remotePolicy.check(u.toString());}
        if(remotePolicy!=null){
            // Reject URL-specific overrides and rewrite rules before constructing a transport.
            if(!repo.getConfig().getSubsections("url").isEmpty() || !repo.getConfig().getSubsections("http").isEmpty())throw new SecurityException("Remote transport overrides are not allowed");
            repo.getConfig().setString("http",null,"followRedirects","false");
            repo.getConfig().setBoolean("http",null,"sslVerify",true);
            repo.getConfig().setStringList("http",null,"extraHeader",List.of());
        }
    }
    private <T extends TransportCommand<?,?>> T transport(T command) {
        command.setTimeout(remotePolicy==null?30:remotePolicy.timeoutSeconds());
        if(remotePolicy!=null)command.setTransportConfigCallback(t -> remotePolicy.check(t.getURI().toString()));
        return command;
    }
    public synchronized RemoteState remoteState(String remote) throws Exception {
        checkRemote(remote);
        String branch=info().branch(), local=head();
        if(branch==null || local==null)throw new IOException("A saved local branch is required");
        ObjectId other=repo.resolve("refs/remotes/"+remote+"/"+branch);
        if(other==null)return new RemoteState(branch,local,null,0,0);
        int ahead=0,behind=0;
        try(RevWalk walk=new RevWalk(repo)){
            walk.markStart(walk.parseCommit(ObjectId.fromString(local)));walk.markUninteresting(walk.parseCommit(other));
            for(RevCommit ignored:walk)ahead++;
            walk.reset();walk.markStart(walk.parseCommit(other));walk.markUninteresting(walk.parseCommit(ObjectId.fromString(local)));
            for(RevCommit ignored:walk)behind++;
        }
        return new RemoteState(branch,local,other.name(),ahead,behind);
    }
    public synchronized void fetch(String remote,Credentials credentials) throws Exception {
        audited("FETCH",head(),()->{fetchInternal(remote,credentials);return null;});
    }
    private void fetchInternal(String remote,Credentials credentials) throws Exception {
        safeState();
        checkRemote(remote);
        FetchCommand command=transport(git.fetch().setRemote(remote).setTagOpt(TagOpt.NO_TAGS).setRemoveDeletedRefs(true)
                .setRefSpecs(new RefSpec("+refs/heads/*:refs/remotes/"+remote+"/*")));
        authenticated(command,credentials,command::call);
    }
    public synchronized void pull(String remote,String branch,Credentials credentials) throws Exception {
        clean();
        if(info().branch()==null || head()==null)throw new IOException("A saved local branch is required");
        if(!Repository.isValidRefName("refs/heads/"+branch))throw new IllegalArgumentException("Invalid branch");
        fetch(remote,credentials);String target=resolve("refs/remotes/"+remote+"/"+branch);
        fastForward(target);
    }
    /** Activate a previously fetched immutable commit without contacting a remote. */
    public synchronized void fastForward(String revision) throws Exception {
        fastForward(revision,null);
    }
    /** Optionally record policy-validated host normalization after successful verification. */
    public synchronized void fastForward(String revision,Identity normalizationIdentity) throws Exception {
        clean();String target=resolve(revision);
        if(info().branch()==null || head()==null)throw new IOException("A saved local branch is required");
        try(RevWalk w=new RevWalk(repo)){if(!w.isMergedInto(w.parseCommit(ObjectId.fromString(head())),w.parseCommit(ObjectId.fromString(target))))throw new ConfigurationFailure(ConfigurationFailure.Code.DIVERGENCE);}
        if(head().equals(target))return;
        activate(target,"pull",()->git.merge().include(ObjectId.fromString(target)).setFastForward(MergeCommand.FastForwardMode.FF_ONLY).call(),()->{
            if(normalizationIdentity!=null && !git.status().call().isClean())commit("Record verified catalog reload normalization",normalizationIdentity);
        },normalizationIdentity);
    }
    public synchronized void push(String remote,Credentials credentials) throws Exception {
        audited("PUBLISH",head(),()->{pushInternal(remote,credentials);return null;});
    }
    private void pushInternal(String remote,Credentials credentials) throws Exception {
        safeState();
        checkRemote(remote);String branch=info().branch();if(branch==null)throw new IOException("Detached HEAD");
        for(RevCommit c:git.log().call())validateRevision(c.name()).requireAccepted();
        PushCommand command=transport(git.push().setRemote(remote).setForce(false).setRefSpecs(new RefSpec("refs/heads/"+branch+":refs/heads/"+branch)));
        for(PushResult result:authenticated(command,credentials,command::call))for(RemoteRefUpdate u:result.getRemoteUpdates())if(u.getStatus()!=RemoteRefUpdate.Status.OK&&u.getStatus()!=RemoteRefUpdate.Status.UP_TO_DATE)throw new IOException("Push rejected: "+u.getStatus());
    }
    @Override public synchronized void close(){git.close();}
}
