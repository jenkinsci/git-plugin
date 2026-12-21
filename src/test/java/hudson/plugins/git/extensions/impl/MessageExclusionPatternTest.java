package hudson.plugins.git.extensions.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import hudson.model.TaskListener;
import hudson.plugins.git.GitChangeSet;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Matching of {@link MessageExclusion} patterns against commits parsed from git output, whose comment always ends
 * with a line break.
 */
class MessageExclusionPatternTest {

    private static final String DOCUMENTED_PATTERN = ".*\\[maven-release-plugin\\].*";

    @Test
    void documentedPatternExcludesSingleLineCommit() throws Exception {
        GitChangeSet commit = commit("[maven-release-plugin] prepare release git-5.11.0");
        assertEquals(Boolean.TRUE, isExcluded(DOCUMENTED_PATTERN, commit));
    }

    @Test
    void documentedPatternExcludesSingleLineCommitWithWindowsLineEnding() throws Exception {
        GitChangeSet commit = commit("[maven-release-plugin] prepare for next development iteration\r");
        assertEquals(Boolean.TRUE, isExcluded(DOCUMENTED_PATTERN, commit));
    }

    @Test
    void documentedPatternDoesNotExcludeOtherCommit() throws Exception {
        GitChangeSet commit = commit("Fix the polling of excluded messages");
        assertNull(isExcluded(DOCUMENTED_PATTERN, commit));
    }

    @Test
    void patternWithoutDotAllStillDoesNotMatchAcrossLines() throws Exception {
        GitChangeSet commit = commit("first line", "second line [maven-release-plugin]");
        assertNull(isExcluded(DOCUMENTED_PATTERN, commit));
    }

    @Test
    void dotAllPatternExcludesMultiLineCommit() throws Exception {
        GitChangeSet commit = commit("first line", "second line", "third line [maven-release-plugin]");
        assertEquals(Boolean.TRUE, isExcluded("(?s).*\\[maven-release-plugin\\].*", commit));
    }

    private static Boolean isExcluded(String pattern, GitChangeSet commit) throws Exception {
        return new MessageExclusion(pattern).isRevExcluded(null, null, commit, TaskListener.NULL, null);
    }

    /** Builds a change set from raw {@code git whatchanged} output, as the changelog parser does. */
    private static GitChangeSet commit(String... messageLines) {
        List<String> lines = new ArrayList<>();
        lines.add("commit 4b22f7aacbf22359c46adbdf20b04c09cf8b890e");
        lines.add("tree 789ab01234567890123456789012345678901234");
        lines.add("parent 0123456789012345678901234567890123456789");
        lines.add("author Jane Doe <jane@example.com> 1700000000 +0000");
        lines.add("committer Jane Doe <jane@example.com> 1700000000 +0000");
        lines.add("");
        for (String messageLine : messageLines) {
            lines.add("    " + messageLine);
        }
        lines.add("");
        lines.add(":100644 100644 0123456789012345678901234567890123456789 789ab01234567890123456789012345678901234 M\tpom.xml");
        return new GitChangeSet(lines, true);
    }
}
