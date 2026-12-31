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

    @NonNull
    private final String branch;
    @NonNull
    private final String commit;
    @NonNull
    private final Set<String> remoteUrls;
    @NonNull
    private final List<Repository> repositories;
    @NonNull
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
