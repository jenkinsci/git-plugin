package jenkins.plugins.git;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import hudson.ExtensionList;
import hudson.model.Run;
import hudson.model.User;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jenkins.branch.BranchSource;
import jenkins.model.details.Detail;
import jenkins.model.details.DetailFactory;
import jenkins.model.details.DetailGroup;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.plugins.git.junit.jupiter.WithGitSampleRepo;
import jenkins.plugins.git.traits.BranchDiscoveryTrait;
import jenkins.scm.api.SCMDetailGroup;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.WithoutJenkins;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
@WithGitSampleRepo
class GitDetailFactoryTest {

    private static final String JOB_WITH_OTHER_DETAILS = "other-details";

    private JenkinsRule r;
    private GitSampleRepoRule sampleRepo;
    private GitSampleRepoRule otherRepo;

    @BeforeEach
    void beforeEach(JenkinsRule rule, GitSampleRepoRule repo, GitSampleRepoRule other) throws Exception {
        r = rule;
        sampleRepo = repo;
        otherRepo = other;
        sampleRepo.init();
        sampleRepo.write("Jenkinsfile", "node { checkout scm }");
        sampleRepo.git("add", "Jenkinsfile");
        sampleRepo.git("commit", "--message=files");
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
    }

    @Test
    void showsCheckout() throws Exception {
        WorkflowRun b = build("p", "node { git url: $/" + sampleRepo + "/$, branch: 'master' }");

        List<? extends Detail> details = details(b);
        assertThat(names(details), contains("master", head(sampleRepo), repositoryName(sampleRepo)));

        HtmlPage page = overview(b, "alice");
        assertThat(page.asNormalizedText(), not(containsString(summary(sampleRepo))));
        assertThat(shownDetails(page), hasItems("master", head(sampleRepo), repositoryName(sampleRepo)));
        assertThat(
                page.querySelectorAll("a[class$='details__item'][href='" + r.contextPath + "/" + b.getUrl() + "git']")
                        .stream()
                        .map(link -> link.getTextContent().strip())
                        .toList(),
                contains("master", head(sampleRepo), repositoryName(sampleRepo)));
    }

    @Test
    void classicPageKeepsSummary() throws Exception {
        WorkflowRun b = build("p", "node { git url: $/" + sampleRepo + "/$, branch: 'master' }");

        assertThat(overview(b, "bob").asNormalizedText(), containsString(summary(sampleRepo)));
    }

    @Test
    void stepsAsideForDetailsFromAnotherPlugin() throws Exception {
        WorkflowRun b = build(JOB_WITH_OTHER_DETAILS, "node { git url: $/" + sampleRepo + "/$, branch: 'master' }");

        assertThat(details(b), empty());

        HtmlPage page = overview(b, "alice");
        assertThat(page.asNormalizedText(), not(containsString(summary(sampleRepo))));
        assertThat(shownDetails(page), hasItem("from another plugin"));
        assertThat(shownDetails(page), not(hasItem(head(sampleRepo))));
    }

    @Test
    void linksEveryDetail() throws Exception {
        WorkflowRun b = build("p", "node { git url: $/" + sampleRepo + "/$, branch: 'master' }");

        String buildData = "/" + b.getUrl() + "git";
        assertThat(details(b).stream().map(Detail::getLink).toList(), contains(buildData, buildData, buildData));
    }

    @Test
    void groupsSeveralCheckouts() throws Exception {
        initOtherRepo();
        WorkflowRun b = build(
                "p",
                "node { git url: $/" + sampleRepo + "/$, branch: 'master'; dir('o') { git url: $/" + otherRepo
                        + "/$, branch: 'master' } }");

        List<String> shown = shownDetails(overview(b, "alice"));
        assertThat(shown, not(hasItem(head(sampleRepo))));
        assertThat(names(details(b)), contains("2 Git checkouts"));
        assertThat(shown, hasItem("2 Git checkouts"));
        try (JenkinsRule.WebClient wc = r.createWebClient().login("alice")) {
            HtmlPage page = wc.getPage(b);
            page.<HtmlElement>getFirstByXPath("//button[contains(., '2 Git checkouts')]")
                    .click();
            wc.waitForBackgroundJavaScript(10000);
            assertThat(
                    page.querySelectorAll(".jenkins-dialog tbody tr").stream()
                            .map(row -> ((HtmlElement) row).asNormalizedText().replaceAll("\\s+", " "))
                            .toList(),
                    contains(
                            repositoryName(sampleRepo) + " master " + head(sampleRepo),
                            repositoryName(otherRepo) + " master " + head(otherRepo)));
            assertThat(
                    page.querySelectorAll(".jenkins-dialog tbody tr td:last-child a").stream()
                            .map(link -> ((HtmlElement) link).getAttribute("href"))
                            .toList(),
                    contains(r.contextPath + "/" + b.getUrl() + "git", r.contextPath + "/" + b.getUrl() + "git-2"));
        }
    }

    @Test
    void sameCheckoutIsShownOnce() {
        GitCheckout checkout = new GitCheckout("master", "a".repeat(40), Set.of("repo"), List.of(), "git");
        assertEquals(checkout, new GitCheckout("master", "a".repeat(40), Set.of("repo"), List.of(), "git-2"));
        assertNotEquals(checkout, new GitCheckout("master", "b".repeat(40), Set.of("repo"), List.of(), "git-2"));
        assertNotEquals(checkout, new GitCheckout("master", "a".repeat(40), Set.of("other"), List.of(), "git-2"));
    }

    @Test
    void showsOnlyTheSourceOfMultibranchJob() throws Exception {
        initOtherRepo();
        sampleRepo.write(
                "Jenkinsfile", "node { dir('o') { git url: $/" + otherRepo + "/$, branch: 'master' }; checkout scm }");
        sampleRepo.git("commit", "--all", "--message=two checkouts");
        WorkflowMultiBranchProject mp = r.createProject(WorkflowMultiBranchProject.class, "mp");
        GitSCMSource source = new GitSCMSource(sampleRepo.toString());
        source.setTraits(List.of(new BranchDiscoveryTrait()));
        mp.getSourcesList().add(new BranchSource(source));
        mp.scheduleBuild2(0).getFuture().get();
        r.waitUntilNoActivity();
        WorkflowRun b = mp.getItem("master").getLastBuild();
        r.assertBuildStatusSuccess(b);

        assertThat(names(details(b)), contains("master", head(sampleRepo), repositoryName(sampleRepo)));
    }

    @Test
    void showsNamesOfBranchesOfMultibranchJobAsTheyAre() throws Exception {
        sampleRepo.git("branch", "detached");
        sampleRepo.git("branch", "origin/release");
        sampleRepo.git("branch", "refs/heads/release");
        WorkflowMultiBranchProject mp = r.createProject(WorkflowMultiBranchProject.class, "mp");
        GitSCMSource source = new GitSCMSource(sampleRepo.toString());
        source.setTraits(List.of(new BranchDiscoveryTrait()));
        mp.getSourcesList().add(new BranchSource(source));
        mp.scheduleBuild2(0).getFuture().get();
        r.waitUntilNoActivity();

        for (String branch : List.of("detached", "origin/release", "refs/heads/release")) {
            WorkflowRun b = mp.getItemByBranchName(branch).getLastBuild();
            assertThat(names(details(b)), contains(branch, head(sampleRepo), repositoryName(sampleRepo)));
        }
    }

    @Test
    void commitWithoutBranchHasNoBranchDetail() throws Exception {
        WorkflowRun b = build(
                "p",
                "node { checkout scmGit(branches: [[name: '" + sampleRepo.head() + "']], userRemoteConfigs: [[url: $/"
                        + sampleRepo + "/$]]) }");

        assertThat(names(details(b)), contains(head(sampleRepo), repositoryName(sampleRepo)));
    }

    @Test
    void buildWithoutCheckoutHasNoDetails() throws Exception {
        assertThat(details(build("p", "echo 'hello'")), empty());
    }

    @Test
    @WithoutJenkins
    void toRepositoryNameInvalidUrl() {
        assertThat(GitDetailFactory.toRepositoryName("https://example.com/repo%z"), is("https://example.com/repo%z"));
    }

    @Test
    @WithoutJenkins
    void toRepositoryNameEmptyPath() {
        assertThat(GitDetailFactory.toRepositoryName("https://example.com"), is("example.com"));
    }

    @Test
    @WithoutJenkins
    void toRepositoryNameEmptyHost() {
        assertThat(GitDetailFactory.toRepositoryName("https:///repo"), is("repo"));
    }

    @Test
    @WithoutJenkins
    void toRepositoryNameEmptyURL() {
        assertThat(GitDetailFactory.toRepositoryName("https://"), is("https://"));
    }

    @Test
    @WithoutJenkins
    void toRepositoryNameEmptyHttpURL() {
        assertThat(GitDetailFactory.toRepositoryName("http://"), is("http://"));
    }

    @Test
    @WithoutJenkins
    void toRepositoryLinkInvalidUrl() {
        assertThat(GitDetailFactory.toRepositoryLink("https://example.com/repo%z"), nullValue());
    }

    @Test
    @WithoutJenkins
    void toRepositoryLinkInvalidHttpUrl() {
        assertThat(GitDetailFactory.toRepositoryLink("http://example.com/repo%z"), nullValue());
    }

    @ParameterizedTest
    @CsvSource({
        "https://github.com/jenkinsci/git-plugin.git, jenkinsci/git-plugin, https://github.com/jenkinsci/git-plugin.git",
        "https://user:secret@example.com/group/sub/repo/, group/sub/repo, https://example.com/group/sub/repo/",
        "git@github.com:jenkinsci/git-plugin.git, jenkinsci/git-plugin,",
        "ssh://git@example.com:7999/team/repo.git, team/repo,",
        "file:///srv/git/repo.git, repo,",
        "/srv/git/repo, repo,"
    })
    void repository(String remoteUrl, String name, String link) {
        assertEquals(name, GitDetailFactory.toRepositoryName(remoteUrl));
        assertEquals(link, GitDetailFactory.toRepositoryLink(remoteUrl));
    }

    @ParameterizedTest
    @CsvSource({
        "refs/remotes/origin/master, master",
        "refs/remotes/upstream/feature/x, feature/x",
        "refs/heads/feature/origin/x, feature/origin/x",
        "refs/heads/origin/main, origin/main",
        "origin/release, origin/release",
        "PR-2905, PR-2905"
    })
    void branch(String name, String expected) {
        assertEquals(expected, GitDetailFactory.toBranchName(name));
    }

    private void initOtherRepo() throws Exception {
        otherRepo.init();
        otherRepo.write("other", "");
        otherRepo.git("add", "other");
        otherRepo.git("commit", "--message=other");
    }

    private WorkflowRun build(String name, String script) throws Exception {
        WorkflowJob p = r.createProject(WorkflowJob.class, name);
        p.setDefinition(new CpsFlowDefinition(script, true));
        return r.buildAndAssertSuccess(p);
    }

    private static List<? extends Detail> details(Run<?, ?> b) {
        return ExtensionList.lookupSingleton(GitDetailFactory.class).createFor(b);
    }

    private static List<String> names(List<? extends Detail> details) {
        return details.stream().map(Detail::getDisplayName).toList();
    }

    private static String head(GitSampleRepoRule repo) throws Exception {
        return repo.head().substring(0, 7);
    }

    private static String repositoryName(GitSampleRepoRule repo) {
        return GitDetailFactory.toRepositoryName(repo.toString());
    }

    private HtmlPage overview(Run<?, ?> b, String user) throws Exception {
        try (JenkinsRule.WebClient wc =
                r.createWebClient().withJavaScriptEnabled(false).login(user)) {
            return wc.getPage(b);
        }
    }

    private static String summary(GitSampleRepoRule repo) throws Exception {
        return "Revision: " + repo.head();
    }

    /**
     * The details are in a card or at the top of the page, depending on the version of Jenkins.
     */
    private static List<String> shownDetails(HtmlPage page) {
        return page.querySelectorAll("[class$='details__item']").stream()
                .map(item -> item.getTextContent().strip())
                .toList();
    }

    @TestExtension
    public static class OtherDetailFactory extends DetailFactory<Run> {

        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @Override
        public List<? extends Detail> createFor(Run target) {
            return target.getParent().getName().equals(JOB_WITH_OTHER_DETAILS)
                    ? List.of(new OtherDetail(target))
                    : List.of();
        }
    }

    public static class OtherDetail extends Detail {

        OtherDetail(Run<?, ?> run) {
            super(run);
        }

        @Override
        public String getIconClassName() {
            return "symbol-git-commit-outline plugin-ionicons-api";
        }

        @Override
        public String getDisplayName() {
            return "from another plugin";
        }

        @Override
        public DetailGroup getGroup() {
            return SCMDetailGroup.get();
        }
    }
}
