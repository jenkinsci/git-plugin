package jenkins.plugins.git;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Run;
import java.util.List;
import jenkins.model.details.Detail;
import jenkins.model.details.DetailGroup;
import jenkins.scm.api.SCMDetailGroup;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Several checkouts of a build, which are listed in a dialog.
 *
 * @see GitDetailFactory
 */
@Restricted(NoExternalUse.class)
public class GitCheckoutsDetail extends Detail {

    private final List<GitCheckout> checkouts;

    GitCheckoutsDetail(@NonNull Run<?, ?> run, @NonNull List<GitCheckout> checkouts) {
        super(run);
        this.checkouts = checkouts;
    }

    public List<GitCheckout> getCheckouts() {
        return checkouts;
    }

    @Override
    public String getIconClassName() {
        return "symbol-git-icon plugin-git";
    }

    @Override
    public String getDisplayName() {
        return Messages.GitCheckoutsDetail_DisplayName(checkouts.size());
    }

    @Override
    public DetailGroup getGroup() {
        return SCMDetailGroup.get();
    }
}
