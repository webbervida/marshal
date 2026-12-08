package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReleaseChecksTest {

    static final String BASE =
            "create table links (code text primary key, owner text);\ncreate table clicks (id bigint);".toLowerCase();

    @Test
    void expandOnlyMigrationsPass() {
        assertThat(Gates.lintSql("V9__campaign.sql", """
                ALTER TABLE links ADD COLUMN campaign TEXT;
                CREATE INDEX CONCURRENTLY IF NOT EXISTS links_campaign ON links (campaign);
                CREATE TABLE campaigns (id TEXT PRIMARY KEY);
                CREATE INDEX campaigns_x ON campaigns (id);
                """, BASE)).isEmpty();
    }

    @Test
    void destructiveOrLockingMigrationsAreFlagged() {
        assertThat(Gates.lintSql("V9.sql", "ALTER TABLE links DROP COLUMN owner;", BASE))
                .singleElement()
                .asString()
                .contains("drop column");
        assertThat(Gates.lintSql("V9.sql", "ALTER TABLE links RENAME COLUMN owner TO owner_id;", BASE))
                .isNotEmpty();
        assertThat(Gates.lintSql("V9.sql", "ALTER TABLE links ALTER COLUMN owner TYPE varchar(10);", BASE))
                .isNotEmpty();
        assertThat(Gates.lintSql("V9.sql", "CREATE INDEX links_owner ON links (owner);", BASE))
                .singleElement()
                .asString()
                .contains("CONCURRENTLY");
    }

    @Test
    void commentsDoNotTrigger() {
        assertThat(Gates.lintSql(
                        "V9.sql", "-- we must not drop table links\nALTER TABLE links ADD COLUMN x INT;", BASE))
                .isEmpty();
    }

    @Test
    void featureFlagMustDefaultOff() {
        String on = "shortlink:\n  features:\n    campaigns: true\n";
        String off = "shortlink:\n  features:\n    campaigns: false\n";
        assertThat(Gates.flagDefaultsOff(off, "shortlink.features.campaigns")).isTrue();
        assertThat(Gates.flagDefaultsOff(on, "shortlink.features.campaigns")).isFalse();
        assertThat(Gates.flagDefaultsOff("spring: {}", "shortlink.features.campaigns"))
                .isFalse(); // missing = not shipped dark
    }

    @Test
    void aRollbackNoteInACommentIsNotADestructiveMigration() {
        // B3 trial 4: RR escalated on this comment.
        assertThat(Gates.destructiveStatements("V7.sql", """
                -- flyway:executeInTransaction=false
                -- A failed build leaves an INVALID index: DROP INDEX CONCURRENTLY link_owner_campaign_idx, flyway repair.
                /* or TRUNCATE nothing */
                CREATE INDEX CONCURRENTLY IF NOT EXISTS link_owner_campaign_idx ON link (owner, campaign);
                """)).isEmpty();
    }

    @Test
    void realDropsAndTruncatesAreNamed() {
        assertThat(Gates.destructiveStatements("V9.sql", """
                ALTER TABLE link DROP COLUMN campaign;
                drop index click_code_time_idx;
                TRUNCATE click;
                """))
                .containsExactly("V9.sql: DROP COLUMN", "V9.sql: DROP INDEX", "V9.sql: TRUNCATE");
    }

    @Test
    void documentationBesideTheTestsIsNotBuildConfiguration() {
        assertThat(Gates.buildConfigChanges("""
                pom.xml
                src/test/resources/equivalent-mutants.md
                src/test/resources/notes.txt
                src/test/resources/application-test.yml
                """)).containsExactly("pom.xml", "src/test/resources/application-test.yml");
    }
}
