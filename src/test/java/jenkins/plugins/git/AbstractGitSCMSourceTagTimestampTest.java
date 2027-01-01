package jenkins.plugins.git;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import org.eclipse.jgit.errors.IncorrectObjectTypeException;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.TagBuilder;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.revwalk.RevWalk;
import org.jvnet.hudson.test.Issue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests the timestamp that {@link AbstractGitSCMSource} reports for tags: the tag date for annotated tags and the
 * commit date for lightweight tags, as documented by {@link GitTagSCMHead}.
 */
@Issue("JENKINS-68617")
class AbstractGitSCMSourceTagTimestampTest {

    private static final long COMMIT_TIME_SECONDS = 1_577_934_245L; // 2020-01-02T03:04:05Z
    private static final long TAG_TIME_SECONDS = 1_735_689_600L; // 2025-01-01T00:00:00Z
    private static final long OUTER_TAG_TIME_SECONDS = 1_767_225_600L; // 2026-01-01T00:00:00Z

    private InMemoryRepository repository;
    private ObjectInserter inserter;
    private ObjectId commit;

    @BeforeEach
    void createCommit() throws IOException {
        repository = new InMemoryRepository(new DfsRepositoryDescription("tag-timestamp"));
        inserter = repository.newObjectInserter();
        CommitBuilder builder = new CommitBuilder();
        builder.setTreeId(inserter.insert(new TreeFormatter()));
        builder.setAuthor(person(COMMIT_TIME_SECONDS));
        builder.setCommitter(person(COMMIT_TIME_SECONDS));
        builder.setMessage("old commit");
        commit = inserter.insert(builder);
        inserter.flush();
    }

    @AfterEach
    void close() {
        inserter.close();
        repository.close();
    }

    @Test
    void lightweightTagUsesCommitTime() throws Exception {
        try (RevWalk walk = new RevWalk(repository)) {
            assertEquals(TimeUnit.SECONDS.toMillis(COMMIT_TIME_SECONDS), AbstractGitSCMSource.tagTimestamp(walk, commit));
        }
    }

    @Test
    void annotatedTagUsesTagTime() throws Exception {
        ObjectId tag = insertTag(commit, Constants.OBJ_COMMIT, person(TAG_TIME_SECONDS));
        try (RevWalk walk = new RevWalk(repository)) {
            assertEquals(TimeUnit.SECONDS.toMillis(TAG_TIME_SECONDS), AbstractGitSCMSource.tagTimestamp(walk, tag));
        }
    }

    @Test
    void annotatedTagTimeIsReadWhenTheWalkDoesNotRetainBodies() throws Exception {
        // discovering tags uses a walk that does not retain bodies, and the tagger is part of the tag body
        ObjectId tag = insertTag(commit, Constants.OBJ_COMMIT, person(TAG_TIME_SECONDS));
        try (RevWalk walk = new RevWalk(repository)) {
            walk.setRetainBody(false);
            assertEquals(TimeUnit.SECONDS.toMillis(TAG_TIME_SECONDS), AbstractGitSCMSource.tagTimestamp(walk, tag));
        }
    }

    @Test
    void annotatedTagWithoutTaggerUsesCommitTime() throws Exception {
        ObjectId tag = insertTag(commit, Constants.OBJ_COMMIT, null);
        try (RevWalk walk = new RevWalk(repository)) {
            assertEquals(TimeUnit.SECONDS.toMillis(COMMIT_TIME_SECONDS), AbstractGitSCMSource.tagTimestamp(walk, tag));
        }
    }

    @Test
    void nestedAnnotatedTagUsesTheOutermostTagTime() throws Exception {
        ObjectId inner = insertTag(commit, Constants.OBJ_COMMIT, person(TAG_TIME_SECONDS));
        ObjectId outer = insertTag(inner, Constants.OBJ_TAG, person(OUTER_TAG_TIME_SECONDS));
        try (RevWalk walk = new RevWalk(repository)) {
            assertEquals(
                    TimeUnit.SECONDS.toMillis(OUTER_TAG_TIME_SECONDS), AbstractGitSCMSource.tagTimestamp(walk, outer));
        }
    }

    @Test
    void tagThatDoesNotPointToACommitIsStillRejected() throws Exception {
        ObjectId tree = inserter.insert(new TreeFormatter());
        ObjectId tag = insertTag(tree, Constants.OBJ_TREE, person(TAG_TIME_SECONDS));
        try (RevWalk walk = new RevWalk(repository)) {
            assertThrows(IncorrectObjectTypeException.class, () -> AbstractGitSCMSource.tagTimestamp(walk, tag));
        }
    }

    private ObjectId insertTag(ObjectId target, int targetType, PersonIdent tagger) throws IOException {
        if (tagger == null) {
            // very old tags have no tagger line, which TagBuilder cannot write
            String raw = "object " + target.name() + "\ntype " + Constants.typeString(targetType) + "\ntag v1\n\na tag\n";
            ObjectId id = inserter.insert(Constants.OBJ_TAG, raw.getBytes(StandardCharsets.UTF_8));
            inserter.flush();
            return id;
        }
        TagBuilder builder = new TagBuilder();
        builder.setTag("v1");
        builder.setObjectId(target, targetType);
        builder.setTagger(tagger);
        builder.setMessage("a tag");
        ObjectId id = inserter.insert(builder);
        inserter.flush();
        return id;
    }

    private static PersonIdent person(long seconds) {
        return new PersonIdent("Tagger", "tagger@example.com", new Date(TimeUnit.SECONDS.toMillis(seconds)), TimeZone.getTimeZone("UTC"));
    }
}
