package jenkins.plugins.git;

import com.cloudbees.plugins.credentials.common.StandardCredentials;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.AbortException;
import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Node;
import hudson.model.TaskListener;
import hudson.model.TopLevelItem;
import hudson.EnvVars;
import hudson.FilePath;
import hudson.plugins.git.GitStatus;
import hudson.plugins.git.GitTool;
import hudson.plugins.git.ApiTokenPropertyConfiguration;
import hudson.scm.SCMDescriptor;
import hudson.tools.CommandInstaller;
import hudson.tools.InstallSourceProperty;
import hudson.tools.ToolInstallation;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import hudson.util.StreamTaskListener;
import jenkins.plugins.git.traits.BranchDiscoveryTrait;
import jenkins.plugins.git.traits.TagDiscoveryTrait;
import jenkins.scm.api.SCMEventListener;
import jenkins.scm.api.SCMFile;
import jenkins.scm.api.SCMFileSystem;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.SCMHeadEvent;
import jenkins.scm.api.SCMHeadObserver;
import jenkins.scm.api.SCMRevision;
import jenkins.scm.api.SCMSourceCriteria;
import jenkins.scm.api.SCMSourceDescriptor;
import jenkins.scm.api.SCMSourceOwner;
import jenkins.scm.api.metadata.PrimaryInstanceMetadataAction;
import org.eclipse.jgit.transport.URIish;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.mockito.Mockito;

import static hudson.Functions.isWindows;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author Robin Müller
 */
@WithJenkins
class GitSCMSourceTest {

    private static final String REMOTE = "git@remote:test/project.git";

    private JenkinsRule r;

    private GitStatus gitStatus;

    @BeforeEach
    void beforeEach(JenkinsRule rule) {
        r = rule;
        gitStatus = new GitStatus();
    }

    @Test
    @Deprecated
    void testSourceOwnerTriggeredByDoNotifyCommit() throws Exception {
        String notifyCommitApiToken = ApiTokenPropertyConfiguration.get().generateApiToken("test").getString("value");
        GitSCMSource gitSCMSource = new GitSCMSource("id", REMOTE, "", "*", "", false);
        GitSCMSourceOwner scmSourceOwner = setupGitSCMSourceOwner(gitSCMSource);
        r.getInstance().add(scmSourceOwner, "gitSourceOwner");

        gitStatus.doNotifyCommit(mock(HttpServletRequest.class), REMOTE, "master", "", notifyCommitApiToken);

        SCMHeadEvent event =
                r.getInstance().getExtensionList(SCMEventListener.class).get(SCMEventListenerImpl.class)
                        .waitSCMHeadEvent(1, TimeUnit.SECONDS);
        assertThat(event, notNullValue());
        assertThat((Iterable<SCMHead>) event.heads(gitSCMSource).keySet(), hasItem(is(new GitBranchSCMHead("master"))));
        verify(scmSourceOwner, times(0)).onSCMSourceUpdated(gitSCMSource);

    }

    @Test
    void notifyCommitWithBranchesReportsMatchingSourceOwner() throws Exception {
        GitSCMSourceOwner scmSourceOwner = setupGitSCMSourceOwner(new GitSCMSource(REMOTE));
        when(scmSourceOwner.getFullDisplayName()).thenReturn("gitSourceOwner");
        r.getInstance().add(scmSourceOwner, "gitSourceOwner");

        String response = notifyCommitResponse(REMOTE, "master");

        assertThat(response, allOf(
                Matchers.containsString("Scheduled branch event for gitSourceOwner"),
                Matchers.not(Matchers.containsString("No Git consumers"))));
    }

    @Test
    void notifyCommitWithBranchesReportsNoConsumersForOtherRemote() throws Exception {
        r.getInstance().add(setupGitSCMSourceOwner(new GitSCMSource(REMOTE)), "gitSourceOwner");

        String response = notifyCommitResponse("git@remote:test/other.git", "master");

        assertThat(response, allOf(
                Matchers.containsString("No Git consumers using SCM API plugin"),
                Matchers.not(Matchers.containsString("Scheduled branch event"))));
    }

    @Test
    void notifyCommitWithBranchesSkipsSourceOwnerThatCannotBeRead() throws Exception {
        GitSCMSourceOwner brokenOwner = mock(GitSCMSourceOwner.class);
        when(brokenOwner.hasPermission(Item.READ)).thenReturn(true);
        when(brokenOwner.getSCMSources()).thenThrow(new IllegalStateException("unreadable configuration"));
        r.getInstance().add(brokenOwner, "brokenOwner");
        GitSCMSourceOwner scmSourceOwner = setupGitSCMSourceOwner(new GitSCMSource(REMOTE));
        when(scmSourceOwner.getFullDisplayName()).thenReturn("gitSourceOwner");
        r.getInstance().add(scmSourceOwner, "gitSourceOwner");

        String response = notifyCommitResponse(REMOTE, "master");

        assertThat(response, Matchers.containsString("Scheduled branch event for gitSourceOwner"));
        SCMHeadEvent<?> event =
                r.getInstance().getExtensionList(SCMEventListener.class).get(SCMEventListenerImpl.class)
                        .waitSCMHeadEvent(1, TimeUnit.SECONDS);
        assertThat(event, notNullValue());
    }

    private static String notifyCommitResponse(String url, String... branches) throws Exception {
        StringWriter body = new StringWriter();
        try (PrintWriter w = new PrintWriter(body)) {
            for (GitStatus.ResponseContributor contributor : new GitSCMSource.ListenerImpl()
                    .onNotifyCommit("test", new URIish(url), null, Collections.emptyList(), branches)) {
                contributor.writeBody(w);
            }
        }
        return body.toString();
    }

    private GitSCMSourceOwner setupGitSCMSourceOwner(GitSCMSource gitSCMSource) {
        GitSCMSourceOwner owner = mock(GitSCMSourceOwner.class);
        when(owner.hasPermission(Item.READ)).thenReturn(true, true, true);
        when(owner.getSCMSources()).thenReturn(Collections.singletonList(gitSCMSource));
        return owner;
    }

    /* Intentionally made public to prevent Java 11 mocking failure
     * due to class loading of a non-public interface in a different
     * class loader than the mocking framework. Since this is a test,
     * it seems quite safe to make the interface slightly more visible
     * than private.
     *
     * The message from mockito is:
     *
     * The type is not public and its mock class is loaded by a different class loader.
     * This can have multiple reasons:
     *  - You are mocking a class with additional interfaces of another class loader
     *  - Mockito is loaded by a different class loader than the mocked type (e.g. with OSGi)
     *  - The thread's context class loader is different than the mock's class loader
     *
     */
    public interface GitSCMSourceOwner extends TopLevelItem, SCMSourceOwner {
    }

    @TestExtension
    public static class SCMEventListenerImpl extends SCMEventListener {

        SCMHeadEvent<?> head = null;

        @Override
        public void onSCMHeadEvent(SCMHeadEvent<?> event) {
            synchronized (this) {
                head = event;
                notifyAll();
            }
        }

        public SCMHeadEvent<?> waitSCMHeadEvent(long timeout, TimeUnit units)
                throws TimeoutException, InterruptedException {
            long giveUp = System.currentTimeMillis() + units.toMillis(timeout);
            while (System.currentTimeMillis() < giveUp) {
                synchronized (this) {
                    SCMHeadEvent h = head;
                    if (h != null) {
                        head = null;
                        return h;
                    }
                    wait(Math.max(1L, giveUp - System.currentTimeMillis()));
                }
            }
            throw new TimeoutException();
        }
    }

    @Issue("JENKINS-47526")
    @Test
    void telescopeFetch() throws Exception {

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Map<SCMHead, SCMRevision> result = instance.fetch(SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("foo"), "6769413a79793e242c73d7377f0006c6aea95480"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("manchu"), "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc"
                ),
                new GitTagSCMRevision(
                        new GitTagSCMHead("v1.0.0", 15086193840000L), "315fd8b5cae3363b29050f1aabfc27c985e22f7e"
                )));

        instance.setTraits(Collections.singletonList(new BranchDiscoveryTrait()));
        result = instance.fetch(SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("foo"), "6769413a79793e242c73d7377f0006c6aea95480"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("manchu"), "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc"
                )));

        instance.setTraits(Collections.singletonList(new TagDiscoveryTrait()));
        result = instance.fetch(SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new GitTagSCMRevision(
                        new GitTagSCMHead("v1.0.0", 15086193840000L), "315fd8b5cae3363b29050f1aabfc27c985e22f7e"
                )));
    }

    @Issue("JENKINS-47526")
    @Test
    void telescopeFetchWithCriteria() throws Exception {

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Map<SCMHead, SCMRevision> result = instance.fetch(new MySCMSourceCriteria("Jenkinsfile"),
                SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("foo"), "6769413a79793e242c73d7377f0006c6aea95480"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                ),
                new GitTagSCMRevision(
                        new GitTagSCMHead("v1.0.0", 15086193840000L), "315fd8b5cae3363b29050f1aabfc27c985e22f7e"
                )));
        result = instance.fetch(new MySCMSourceCriteria("README.md"),
                SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("manchu"), "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc"
                )));

        instance.setTraits(Collections.singletonList(new BranchDiscoveryTrait()));
        result = instance.fetch(new MySCMSourceCriteria("Jenkinsfile"), SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("foo"), "6769413a79793e242c73d7377f0006c6aea95480"
                ),
                new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                )));

        instance.setTraits(Collections.singletonList(new TagDiscoveryTrait()));
        result = instance.fetch(new MySCMSourceCriteria("Jenkinsfile"), SCMHeadObserver.collect(), null).result();
        assertThat(result.values(), Matchers.containsInAnyOrder(
                new GitTagSCMRevision(
                        new GitTagSCMHead("v1.0.0", 15086193840000L), "315fd8b5cae3363b29050f1aabfc27c985e22f7e"
                )));
    }

    private final Random chooser = new Random();

    private String getTempDirPath(Path tempDir) {
        return isWindows()
            ? tempDir.toFile().getAbsolutePath()
            : chooser.nextBoolean() ? tempDir.toFile().getAbsolutePath() : tempDir.toUri().toString();
    }

    @Test
    void telescopeFetchWithCriteriaLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetch(new MySCMSourceCriteria("Jenkinsfile"), SCMHeadObserver.collect(), null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Issue("JENKINS-47526")
    @Test
    void telescopeFetchRevisions() throws Exception {

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Set<String> result = instance.fetchRevisions(null, null);
        assertThat(result, containsInAnyOrder("foo", "bar", "manchu", "v1.0.0"));

        instance.setTraits(Collections.singletonList(new BranchDiscoveryTrait()));
        result = instance.fetchRevisions(null, null);
        assertThat(result, containsInAnyOrder("foo", "bar", "manchu"));

        instance.setTraits(Collections.singletonList(new TagDiscoveryTrait()));
        result = instance.fetchRevisions(null, null);
        assertThat(result, containsInAnyOrder("v1.0.0"));
    }

    @Test
    void telescopeFetchRevisionsLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetchRevisions(null, null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Issue("JENKINS-47526")
    @Test
    void telescopeFetchRevision() throws Exception {

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        assertThat(instance.fetch(new SCMHead("foo"), null),
                hasProperty("hash", is("6769413a79793e242c73d7377f0006c6aea95480")));
        assertThat(instance.fetch(new GitBranchSCMHead("foo"), null),
                hasProperty("hash", is("6769413a79793e242c73d7377f0006c6aea95480")));
        assertThat(instance.fetch(new SCMHead("bar"), null),
                hasProperty("hash", is("3f0b897057d8b43d3b9ff55e3fdefbb021493470")));
        assertThat(instance.fetch(new SCMHead("manchu"), null),
                hasProperty("hash", is("a94782d8d90b56b7e0d277c04589bd2e6f70d2cc")));
        assertThat(instance.fetch(new GitTagSCMHead("v1.0.0", 0L), null),
                hasProperty("hash", is("315fd8b5cae3363b29050f1aabfc27c985e22f7e")));
    }

    @Test
    void telescopeFetchRevisionLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetch(new SCMHead("foo"), null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Issue("JENKINS-47526")
    @Test
    void telescopeFetchRevisionByName() throws Exception {

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        assertThat(instance.fetch("foo", null, null),
                hasProperty("hash", is("6769413a79793e242c73d7377f0006c6aea95480")));
        assertThat(instance.fetch("bar", null, null),
                hasProperty("hash", is("3f0b897057d8b43d3b9ff55e3fdefbb021493470")));
        assertThat(instance.fetch("manchu", null, null),
                hasProperty("hash", is("a94782d8d90b56b7e0d277c04589bd2e6f70d2cc")));
        assertThat(instance.fetch("v1.0.0", null, null),
                hasProperty("hash", is("315fd8b5cae3363b29050f1aabfc27c985e22f7e")));
    }

    @Test
    void telescopeFetchRevisionByNameLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        assertThat(GitSCMTelescope.of(instance), nullValue());
        instance.setOwner(mock(SCMSourceOwner.class));
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetch("foo", null, null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Test
    void nullTelescopeFetchRevisionByNameLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        assertThat(GitSCMTelescope.of(instance), nullValue());
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetch("foo", null, null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Issue("JENKINS-47526")
    @Test
    void telescopeFetchActions() throws Exception {

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        assertThat(GitSCMTelescope.of(instance), nullValue());
        AbstractGitSCMSourceTest.ActionableSCMSourceOwner owner =
                Mockito.mock(AbstractGitSCMSourceTest.ActionableSCMSourceOwner.class);
        when(owner.getSCMSource(instance.getId())).thenReturn(instance);
        when(owner.getSCMSources()).thenReturn(Collections.singletonList(instance));
        instance.setOwner(owner);
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));

        List<Action> actions = instance.fetchActions(null, null);
        assertThat(actions,
                contains(allOf(
                        instanceOf(GitRemoteHeadRefAction.class),
                        hasProperty("remote", is("http://git.test/telescope.git")),
                        hasProperty("name", is("manchu"))
                ))
        );
        when(owner.getActions(GitRemoteHeadRefAction.class))
                .thenReturn(Collections.singletonList((GitRemoteHeadRefAction) actions.get(0)));

        assertThat(instance.fetchActions(new SCMHead("foo"), null, null), is(Collections.<Action>emptyList()));
        assertThat(instance.fetchActions(new SCMHead("bar"), null, null), is(Collections.<Action>emptyList()));
        assertThat(instance.fetchActions(new SCMHead("manchu"), null, null), contains(
                instanceOf(PrimaryInstanceMetadataAction.class)));
        assertThat(instance.fetchActions(new GitTagSCMHead("v1.0.0", 0L), null, null),
                is(Collections.<Action>emptyList()));
    }

    @Test
    void telescopeFetchActionsLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        assertThat(GitSCMTelescope.of(instance), nullValue());
        AbstractGitSCMSourceTest.ActionableSCMSourceOwner owner
                = Mockito.mock(AbstractGitSCMSourceTest.ActionableSCMSourceOwner.class);
        when(owner.getSCMSource(instance.getId())).thenReturn(instance);
        when(owner.getSCMSources()).thenReturn(Collections.singletonList(instance));
        instance.setOwner(owner);
        assertThat(GitSCMTelescope.of(instance), notNullValue());

        instance.setTraits(Arrays.asList(new BranchDiscoveryTrait(), new TagDiscoveryTrait()));

        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetchActions(null, null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Issue("JENKINS-52754")
    @Test
    void gitSCMSourceShouldResolveToolsForMaster() throws Exception {
        if (isWindows()) { // Runs on Unix only
            /* Do not distract warnings system by using assumeThat to skip tests */
            return;
        }
        TaskListener log = StreamTaskListener.fromStdout();
        HelloToolInstaller inst = new HelloToolInstaller(r.jenkins.getSelfLabel().getName(), "echo Hello", "git");
        GitTool t = new GitTool("myGit", null, Collections.singletonList(
                new InstallSourceProperty(Collections.singletonList(inst))));
        t.getDescriptor().setInstallations(t);

        GitTool defaultTool = GitTool.getDefaultInstallation();
        GitTool resolved = (GitTool) defaultTool.translate(r.jenkins, new EnvVars(), TaskListener.NULL);
        assertThat(resolved.getGitExe(), org.hamcrest.CoreMatchers.containsString("git"));

        GitSCMSource instance = new GitSCMSource("http://git.test/telescope.git");
        instance.fetchRevisions(log, null);
        assertTrue(inst.isInvoked(), "Installer should be invoked");
    }

    @Test
    void gitSCMSourceShouldResolveToolsForMasterLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetchRevisions(StreamTaskListener.fromStdout(), null);
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    @Test
    void gitSCMSourceFetchLocalRepository(@TempDir Path tempDir) throws Exception {
        GitSCMSource instance = new GitSCMSource(getTempDirPath(tempDir));
        Exception ex = assertThrowsExactly(AbortException.class, () -> {
            instance.fetch(StreamTaskListener.fromStdout());
        });
        assertThat(ex.getMessage(), containsString("aborted because it references a local directory"));
    }

    private static class HelloToolInstaller extends CommandInstaller {

        private boolean invoked;

        public HelloToolInstaller(String label, String command, String toolHome) {
            super(label, command, toolHome);
        }

        public boolean isInvoked() {
            return invoked;
        }

        @Override
        public FilePath performInstallation(ToolInstallation toolInstallation, Node node, TaskListener taskListener) throws IOException, InterruptedException {
            taskListener.error("Hello, world!");
            invoked = true;
            return super.performInstallation(toolInstallation, node, taskListener);
        }
    }

    @TestExtension
    public static class MyGitSCMTelescope extends GitSCMTelescope {
        @Override
        public boolean supports(@NonNull String remote) {
            String filePrefix = "file://";
            if (remote.startsWith(filePrefix)) {
                remote = remote.substring(filePrefix.length());
            }
            return "http://git.test/telescope.git".equals(remote) || Files.exists(Path.of(remote));
        }

        @Override
        public boolean supportsDescriptor(SCMDescriptor descriptor) {
            return false;
        }

        @Override
        public boolean supportsDescriptor(SCMSourceDescriptor descriptor) {
            return false;
        }

        @Override
        public void validate(@NonNull String remote, StandardCredentials credentials)
                throws IOException, InterruptedException {
        }

        @Override
        protected SCMFileSystem build(@NonNull String remote, StandardCredentials credentials,
                                      @NonNull SCMHead head,
                                      final SCMRevision rev) throws IOException, InterruptedException {
            final String hash;
            if (rev instanceof AbstractGitSCMSource.SCMRevisionImpl impl) {
                hash = impl.getHash();
            } else {
                switch (head.getName()) {
                    case "foo":
                        hash = "6769413a79793e242c73d7377f0006c6aea95480";
                        break;
                    case "bar":
                        hash = "3f0b897057d8b43d3b9ff55e3fdefbb021493470";
                        break;
                    case "manchu":
                        hash = "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc";
                        break;
                    case "v1.0.0":
                        hash = "315fd8b5cae3363b29050f1aabfc27c985e22f7e";
                        break;
                    default:
                        return null;
                }
            }
            return new SCMFileSystem(rev) {
                @Override
                public long lastModified() throws IOException, InterruptedException {
                    return switch (hash) {
                        case "6769413a79793e242c73d7377f0006c6aea95480" -> 15086163840000L;
                        case "3f0b897057d8b43d3b9ff55e3fdefbb021493470" -> 15086173840000L;
                        case "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc" -> 15086183840000L;
                        case "315fd8b5cae3363b29050f1aabfc27c985e22f7e" -> 15086193840000L;
                        default -> 0L;
                    };
                }

                @NonNull
                @Override
                public SCMFile getRoot() {
                    return new MySCMFile(hash);
                }
            };
        }

        @Override
        public long getTimestamp(@NonNull String remote, StandardCredentials credentials, @NonNull String refOrHash)
                throws IOException, InterruptedException {
            switch (refOrHash) {
                case "refs/heads/foo":
                    refOrHash = "6769413a79793e242c73d7377f0006c6aea95480";
                    break;
                case "refs/heads/bar":
                    refOrHash = "3f0b897057d8b43d3b9ff55e3fdefbb021493470";
                    break;
                case "refs/heads/manchu":
                    refOrHash = "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc";
                    break;
                case "refs/tags/v1.0.0":
                    refOrHash = "315fd8b5cae3363b29050f1aabfc27c985e22f7e";
                    break;
            }
            return switch (refOrHash) {
                case "6769413a79793e242c73d7377f0006c6aea95480" -> 15086163840000L;
                case "3f0b897057d8b43d3b9ff55e3fdefbb021493470" -> 15086173840000L;
                case "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc" -> 15086183840000L;
                case "315fd8b5cae3363b29050f1aabfc27c985e22f7e" -> 15086193840000L;
                default -> 0L;
            };
        }

        @Override
        public SCMRevision getRevision(@NonNull String remote, StandardCredentials credentials,
                                       @NonNull String refOrHash)
                throws IOException, InterruptedException {
            return switch (refOrHash) {
                case "refs/heads/foo" -> new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("foo"), "6769413a79793e242c73d7377f0006c6aea95480"
                );
                case "refs/heads/bar" -> new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                );
                case "refs/heads/manchu" -> new AbstractGitSCMSource.SCMRevisionImpl(
                        new SCMHead("manchu"), "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc"
                );
                case "refs/tags/v1.0.0" -> new GitTagSCMRevision(
                        new GitTagSCMHead("v1.0.0", 15086193840000L),
                        "315fd8b5cae3363b29050f1aabfc27c985e22f7e"
                );
                default -> null;
            };
        }

        @Override
        public Iterable<SCMRevision> getRevisions(@NonNull String remote, StandardCredentials credentials,
                                                  @NonNull Set<ReferenceType> referenceTypes)
                throws IOException, InterruptedException {
            return Arrays.asList(
                    new AbstractGitSCMSource.SCMRevisionImpl(
                            new SCMHead("foo"), "6769413a79793e242c73d7377f0006c6aea95480"
                    ),
                    new AbstractGitSCMSource.SCMRevisionImpl(
                            new SCMHead("bar"), "3f0b897057d8b43d3b9ff55e3fdefbb021493470"
                    ),
                    new AbstractGitSCMSource.SCMRevisionImpl(
                            new SCMHead("manchu"), "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc"
                    ),
                    new GitTagSCMRevision(
                            new GitTagSCMHead("v1.0.0", 15086193840000L), "315fd8b5cae3363b29050f1aabfc27c985e22f7e"
                    )
            );
        }

        @Override
        public String getDefaultTarget(@NonNull String remote, StandardCredentials credentials)
                throws IOException, InterruptedException {
            return "manchu";
        }

        private static class MySCMFile extends SCMFile {
            private final String hash;
            private final SCMFile.Type type;

            public MySCMFile(String hash) {
                this.hash = hash;
                this.type = Type.DIRECTORY;
            }

            public MySCMFile(MySCMFile parent, String name, SCMFile.Type type) {
                super(parent, name);
                this.type = type;
                this.hash = parent.hash;
            }

            @NonNull
            @Override
            protected SCMFile newChild(@NonNull String name, boolean assumeIsDirectory) {
                return new MySCMFile(this, name, assumeIsDirectory ? Type.DIRECTORY : Type.REGULAR_FILE);
            }

            @NonNull
            @Override
            public Iterable<SCMFile> children() throws IOException, InterruptedException {
                if (parent().isRoot()) {
                    switch (hash) {
                        case "6769413a79793e242c73d7377f0006c6aea95480":
                            return Collections.singleton(newChild("Jenkinsfile", false));
                        case "3f0b897057d8b43d3b9ff55e3fdefbb021493470":
                            return Arrays.asList(newChild("Jenkinsfile", false),
                                    newChild("README.md", false));
                        case "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc":
                            return Collections.singleton(newChild("README.md", false));
                        case "315fd8b5cae3363b29050f1aabfc27c985e22f7e":
                            return Collections.singleton(newChild("Jenkinsfile", false));
                    }
                }
                return Collections.emptySet();
            }

            @Override
            public long lastModified() throws IOException, InterruptedException {
                return switch (hash) {
                    case "6769413a79793e242c73d7377f0006c6aea95480" -> 15086163840000L;
                    case "3f0b897057d8b43d3b9ff55e3fdefbb021493470" -> 15086173840000L;
                    case "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc" -> 15086183840000L;
                    case "315fd8b5cae3363b29050f1aabfc27c985e22f7e" -> 15086193840000L;
                    default -> 0L;
                };
            }

            @NonNull
            @Override
            protected Type type() throws IOException, InterruptedException {
                switch (hash) {
                    case "6769413a79793e242c73d7377f0006c6aea95480":
                        switch (getPath()) {
                            case "Jenkinsfile":
                                return Type.REGULAR_FILE;
                        }
                        break;
                    case "3f0b897057d8b43d3b9ff55e3fdefbb021493470":
                        switch (getPath()) {
                            case "Jenkinsfile":
                                return Type.REGULAR_FILE;
                            case "README.md":
                                return Type.REGULAR_FILE;
                        }
                        break;
                    case "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc":
                        switch (getPath()) {
                            case "README.md":
                                return Type.REGULAR_FILE;
                        }
                        break;
                    case "315fd8b5cae3363b29050f1aabfc27c985e22f7e":
                        switch (getPath()) {
                            case "Jenkinsfile":
                                return Type.REGULAR_FILE;
                        }
                        break;
                }
                return type == Type.DIRECTORY ? type : Type.NONEXISTENT;
            }

            @NonNull
            @Override
            public InputStream content() throws IOException, InterruptedException {
                switch (hash) {
                    case "6769413a79793e242c73d7377f0006c6aea95480":
                        switch (getPath()) {
                            case "Jenkinsfile":
                                return new ByteArrayInputStream("pipeline{}".getBytes(StandardCharsets.UTF_8));
                        }
                        break;
                    case "3f0b897057d8b43d3b9ff55e3fdefbb021493470":
                        switch (getPath()) {
                            case "Jenkinsfile":
                                return new ByteArrayInputStream("pipeline{}".getBytes(StandardCharsets.UTF_8));
                            case "README.md":
                                return new ByteArrayInputStream("Welcome".getBytes(StandardCharsets.UTF_8));
                        }
                        break;
                    case "a94782d8d90b56b7e0d277c04589bd2e6f70d2cc":
                        switch (getPath()) {
                            case "README.md":
                                return new ByteArrayInputStream("Welcome".getBytes(StandardCharsets.UTF_8));
                        }
                        break;
                    case "315fd8b5cae3363b29050f1aabfc27c985e22f7e":
                        switch (getPath()) {
                            case "Jenkinsfile":
                                return new ByteArrayInputStream("pipeline{}".getBytes(StandardCharsets.UTF_8));
                        }
                        break;
                }
                throw new FileNotFoundException(getPath() + " does not exist");
            }
        }
    }

    private static class MySCMSourceCriteria implements SCMSourceCriteria {

        private final String path;

        private MySCMSourceCriteria(String path) {
            this.path = path;
        }

        @Override
        public boolean isHead(@NonNull Probe probe, @NonNull TaskListener listener) throws IOException {
            return SCMFile.Type.REGULAR_FILE.equals(probe.stat(path).getType());
        }
    }
}
