package jenkins.plugins.git;

import nl.jqno.equalsverifier.EqualsVerifier;
import org.junit.jupiter.api.Test;

class GitCheckoutTest {
    @Test
    void equalsContractGitCheckout() {
        EqualsVerifier.forClass(GitCheckout.class)
                .withIgnoredFields("repositories", "url")
                .verify();
    }
}
