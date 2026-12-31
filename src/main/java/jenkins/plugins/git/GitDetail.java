package jenkins.plugins.git;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Run;
import jenkins.model.details.Detail;
import jenkins.model.details.DetailGroup;
import jenkins.scm.api.SCMDetailGroup;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * A branch, commit or repository that was checked out by a build.
 *
 * @see GitDetailFactory
 */
@Restricted(NoExternalUse.class)
public class GitDetail extends Detail {

    private final String iconClassName;
    private final String displayName;
    private final String link;

    GitDetail(
            @NonNull Run<?, ?> run,
            @NonNull String iconClassName,
            @NonNull String displayName,
            @CheckForNull String link) {
        super(run);
        this.iconClassName = iconClassName;
        this.displayName = displayName;
        this.link = link;
    }

    @Override
    public String getIconClassName() {
        return iconClassName;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String getLink() {
        return link;
    }

    @Override
    public DetailGroup getGroup() {
        return SCMDetailGroup.get();
    }
}
