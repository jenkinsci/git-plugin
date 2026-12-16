package jenkins.plugins.git;

import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * A commit checked out by a build, as shown in the details of the build.
 * <p>Checkouts of the same commit and branch from the same repositories are equal, whatever their URL is.
 */
@Restricted(NoExternalUse.class)
public final class GitCheckout {

    private final String branch;
    private final String commit;
    private final Set<String> remoteUrls;
    private final List<Repository> repositories;
    private final String url;

    GitCheckout(
            @NonNull String branch,
            @NonNull String commit,
            @NonNull Set<String> remoteUrls,
            @NonNull List<Repository> repositories,
            @NonNull String url) {
        this.branch = branch;
        this.commit = commit;
        this.remoteUrls = remoteUrls;
        this.repositories = repositories;
        this.url = url;
    }

    /**
     * @return the branch names, empty if there are none
     */
    @NonNull
    public String getBranch() {
        return branch;
    }

    @NonNull
    public String getShortCommit() {
        return commit.substring(0, 7);
    }

    @NonNull
    public List<Repository> getRepositories() {
        return repositories;
    }

    /**
     * @return the URL of the build data page of this checkout
     */
    @NonNull
    public String getUrl() {
        return url;
    }

    /**
     * @return everything about this checkout in one line, for example {@code jenkinsci/git-plugin (master, 1a2b3c4)}
     */
    @NonNull
    String getSummary() {
        String revision = branch.isEmpty() ? getShortCommit() : branch + ", " + getShortCommit();
        return repositoryNames().isEmpty() ? revision : String.join(", ", repositoryNames()) + " (" + revision + ")";
    }

    private List<String> repositoryNames() {
        return repositories.stream().map(Repository::getName).toList();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof GitCheckout other
                && branch.equals(other.branch)
                && commit.equals(other.commit)
                && remoteUrls.equals(other.remoteUrls);
    }

    @Override
    public int hashCode() {
        return Objects.hash(branch, commit, remoteUrls);
    }

    /**
     * A repository a commit was checked out from.
     */
    @Restricted(NoExternalUse.class)
    public static final class Repository {

        private final String name;
        private final String url;

        Repository(@NonNull String name, @NonNull String url) {
            this.name = name;
            this.url = url;
        }

        @NonNull
        public String getName() {
            return name;
        }

        /**
         * @return the web page of the repository, or the build data page if it doesn't have one
         */
        @NonNull
        public String getUrl() {
            return url;
        }
    }
}
