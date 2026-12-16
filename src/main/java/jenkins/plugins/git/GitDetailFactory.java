package jenkins.plugins.git;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.model.Run;
import hudson.plugins.git.Branch;
import hudson.plugins.git.Revision;
import hudson.plugins.git.util.BuildData;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import jenkins.model.details.Detail;
import jenkins.model.details.DetailFactory;
import jenkins.scm.api.SCMDetailGroup;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.SCMSource;
import org.eclipse.jgit.transport.URIish;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;

/**
 * Shows the branch, commit and repository of a build in its details.
 * <p>Plugins for a specific Git host, such as GitHub Branch Source, provide richer details for their own jobs.
 * This factory provides nothing for a build which already has SCM details from another plugin.
 */
@Extension
@Restricted(NoExternalUse.class)
@SuppressWarnings("rawtypes")
public class GitDetailFactory extends DetailFactory<Run> {

    private static final String REPOSITORY_ICON = "symbol-git-icon plugin-git";

    /**
     * Whether Jenkins has the {@code l:dialog} tag, which was added in 2.530.
     */
    private static final boolean DIALOG_SUPPORTED = Jenkins.class.getResource("/lib/layout/dialog.jelly") != null;

    @Override
    public Class<Run> type() {
        return Run.class;
    }

    @NonNull
    @Override
    public List<? extends Detail> createFor(@NonNull Run target) {
        Run<?, ?> run = target;
        List<BuildData> checkouts = getCheckouts(run);
        if (checkouts.isEmpty() || hasDetailsFromAnotherPlugin(run)) {
            return Collections.emptyList();
        }

        return toDetails(
                run,
                checkouts.stream()
                        .map(checkout -> toCheckout(run, checkout))
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList(),
                DIALOG_SUPPORTED);
    }

    /**
     * A single checkout is shown in full. Several are grouped, so that it's clear which commit is from which repository.
     */
    static List<? extends Detail> toDetails(Run<?, ?> run, List<GitCheckout> checkouts, boolean dialogSupported) {
        if (checkouts.size() > 1) {
            return dialogSupported
                    ? List.of(new GitCheckoutsDetail(run, checkouts))
                    : checkouts.stream()
                            .map(checkout ->
                                    new GitDetail(run, REPOSITORY_ICON, checkout.getSummary(), checkout.getUrl()))
                            .toList();
        }

        List<Detail> details = new ArrayList<>();
        for (GitCheckout checkout : checkouts) {
            if (!checkout.getBranch().isEmpty()) {
                details.add(new GitDetail(
                        run, "symbol-git-branch-outline plugin-ionicons-api", checkout.getBranch(), checkout.getUrl()));
            }
            details.add(new GitDetail(
                    run,
                    "symbol-git-commit-outline plugin-ionicons-api",
                    checkout.getShortCommit(),
                    checkout.getUrl()));
            for (GitCheckout.Repository repository : checkout.getRepositories()) {
                details.add(new GitDetail(run, REPOSITORY_ICON, repository.getName(), repository.getUrl()));
            }
        }
        return details;
    }

    @CheckForNull
    private static GitCheckout toCheckout(Run<?, ?> run, BuildData checkout) {
        Revision revision = checkout.getLastBuiltRevision();
        if (revision == null) {
            return null;
        }
        String branch = revision.getBranches().stream()
                .map(Branch::getName)
                .filter(name -> name != null && !isPlaceholder(run, name))
                .map(GitDetailFactory::toBranchName)
                .filter(name -> !name.isEmpty())
                .distinct()
                .collect(Collectors.joining(", "));
        String url = getBuildDataUrl(run, checkout);
        Set<String> remoteUrls = checkout.getRemoteUrls().stream()
                .filter(remoteUrl -> remoteUrl != null && !remoteUrl.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<GitCheckout.Repository> repositories = remoteUrls.stream()
                .map(remoteUrl -> new GitCheckout.Repository(
                        toRepositoryName(remoteUrl), Objects.requireNonNullElse(toRepositoryLink(remoteUrl), url)))
                .toList();
        return new GitCheckout(branch, revision.getSha1String(), remoteUrls, repositories, url);
    }

    /**
     * The checkout of the repository the job was created from if there is one, otherwise all checkouts of the build.
     */
    private static List<BuildData> getCheckouts(Run<?, ?> run) {
        List<BuildData> checkouts = run.getActions(BuildData.class);
        if (checkouts.size() > 1
                && SCMSource.SourceByItem.findSource(run.getParent()) instanceof AbstractGitSCMSource source) {
            List<BuildData> ofSource = checkouts.stream()
                    .filter(checkout -> checkout.hasBeenReferenced(source.getRemote()))
                    .toList();
            if (!ofSource.isEmpty()) {
                return ofSource;
            }
        }
        return checkouts;
    }

    @SuppressWarnings("unchecked")
    private boolean hasDetailsFromAnotherPlugin(Run<?, ?> run) {
        for (DetailFactory factory : ExtensionList.lookup(DetailFactory.class)) {
            if (factory != this && factory.type().isInstance(run)) {
                List<? extends Detail> details = factory.createFor(run);
                if (details.stream().anyMatch(detail -> detail.getGroup() instanceof SCMDetailGroup)) {
                    return true;
                }
            }
        }
        return false;
    }

    @NonNull
    private static String getBuildDataUrl(Run<?, ?> run, BuildData checkout) {
        StaplerRequest2 request = Stapler.getCurrentRequest2();
        String contextPath = request == null ? "" : request.getContextPath();
        return contextPath + "/" + run.getUrl() + checkout.getUrlName();
    }

    /**
     * Whether the name stands for a commit that was checked out without a branch, rather than for a branch of that name.
     */
    private static boolean isPlaceholder(Run<?, ?> run, String name) {
        if (!name.equals("detached")) {
            return false;
        }
        SCMHead head = SCMHead.HeadByItem.findHead(run.getParent());
        return head == null || !head.getName().equals(name);
    }

    /**
     * The name of the branch a ref is for. Anything else is a name already, even if it looks like it has a remote in it:
     * multibranch projects use the names of branches as they are.
     */
    static String toBranchName(@NonNull String name) {
        return name.startsWith("refs/heads/")
                ? name.substring("refs/heads/".length())
                : name.replaceFirst("^refs/remotes/[^/]+/", "");
    }

    /**
     * The path for a hosted repository, for example {@code jenkinsci/git-plugin}, or the directory name for a local one.
     */
    static String toRepositoryName(@NonNull String remoteUrl) {
        try {
            URIish uri = new URIish(remoteUrl);
            if (uri.getHost() != null && uri.getPath() != null) {
                String path = uri.getPath().replaceAll("^/+|/+$", "").replaceFirst("[.]git$", "");
                if (!path.isEmpty()) {
                    return path;
                }
            }
            return uri.getHumanishName();
        } catch (URISyntaxException | IllegalArgumentException e) {
            return remoteUrl;
        }
    }

    /**
     * The URL without any credentials it contains, or {@code null} if it can't be opened in a browser.
     */
    @CheckForNull
    static String toRepositoryLink(@NonNull String remoteUrl) {
        if (!remoteUrl.startsWith("http://") && !remoteUrl.startsWith("https://")) {
            return null;
        }
        try {
            return new URIish(remoteUrl).setUser(null).setPass(null).toString();
        } catch (URISyntaxException e) {
            return null;
        }
    }
}
