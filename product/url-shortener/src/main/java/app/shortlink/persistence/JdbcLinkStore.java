package app.shortlink.persistence;

import app.shortlink.domain.IdempotencyClaim;
import app.shortlink.domain.IdempotentCreate;
import app.shortlink.domain.Link;
import app.shortlink.domain.LinkStore;
import app.shortlink.domain.OwnerId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link LinkStore} on the {@code link} and {@code idempotency_key} tables. A link and its idempotency row are
 * written in one transaction. {@code link.code} is {@code COLLATE "C"}, so codes and aliases are case-sensitive.
 */
@Repository
public class JdbcLinkStore implements LinkStore {

    private static final String INSERT = """
            INSERT INTO link (code, owner, target_url, expires_at, disabled, created_at, campaign)
            VALUES (:code, :owner, :url, :expiresAt, :disabled, :createdAt, :campaign)
            ON CONFLICT (code) DO NOTHING
            """;

    // ON CONFLICT DO NOTHING waits for a concurrent uncommitted insert of the same key and then skips the row,
    // so a lost race shows up as 0 rows instead of an exception that would abort the transaction.
    private static final String INSERT_IDEMPOTENCY = """
            INSERT INTO idempotency_key (owner, idem_key, request_hash, link_code, created_at)
            VALUES (:owner, :key, :hash, :code, :createdAt)
            ON CONFLICT (owner, idem_key) DO NOTHING
            """;

    private static final String SELECT =
            "SELECT code, owner, target_url, expires_at, disabled, created_at, campaign FROM link ";

    private static final String SELECT_IDEMPOTENT = """
            SELECT i.request_hash, l.code, l.owner, l.target_url, l.expires_at, l.disabled, l.created_at, l.campaign
            FROM idempotency_key i JOIN link l ON l.code = i.link_code
            WHERE i.owner = :owner AND i.idem_key = :key
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public JdbcLinkStore(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public InsertOutcome insert(Link link, IdempotencyClaim claim) {
        InsertOutcome outcome = tx.execute(status -> {
            int rows = jdbc.sql(INSERT)
                    .param("code", link.code())
                    .param("owner", link.owner().value())
                    .param("url", link.url())
                    .param("expiresAt", toOffset(link.expiresAt()))
                    .param("disabled", link.disabled())
                    .param("createdAt", toOffset(link.createdAt()))
                    .param("campaign", link.campaign(), Types.VARCHAR)
                    .update();
            if (rows != 1) {
                return InsertOutcome.CODE_TAKEN;
            }
            if (claim == null) {
                return InsertOutcome.INSERTED;
            }
            int keyRows = jdbc.sql(INSERT_IDEMPOTENCY)
                    .param("owner", claim.owner().value())
                    .param("key", claim.key())
                    .param("hash", claim.requestHash())
                    .param("code", link.code())
                    .param("createdAt", toOffset(link.createdAt()))
                    .update();
            if (keyRows != 1) {
                status.setRollbackOnly(); // drop the link inserted above
                return InsertOutcome.IDEMPOTENCY_KEY_TAKEN;
            }
            return InsertOutcome.INSERTED;
        });
        return Objects.requireNonNull(outcome, "outcome");
    }

    @Override
    public Optional<IdempotentCreate> findIdempotent(OwnerId owner, String idempotencyKey) {
        return jdbc.sql(SELECT_IDEMPOTENT)
                .param("owner", owner.value())
                .param("key", idempotencyKey)
                .query((rs, row) -> new IdempotentCreate(rs.getString("request_hash"), map(rs, row)))
                .optional();
    }

    @Override
    public Optional<Link> findByCode(String code) {
        return jdbc.sql(SELECT + "WHERE code = :code")
                .param("code", code)
                .query(JdbcLinkStore::map)
                .optional();
    }

    @Override
    public List<Link> findByOwner(OwnerId owner) {
        return jdbc.sql(SELECT + "WHERE owner = :owner ORDER BY created_at, code")
                .param("owner", owner.value())
                .query(JdbcLinkStore::map)
                .list();
    }

    @Override
    public void disable(String code) {
        jdbc.sql("UPDATE link SET disabled = true WHERE code = :code AND NOT disabled")
                .param("code", code)
                .update();
    }

    private static Link map(ResultSet rs, int row) throws SQLException {
        return new Link(
                rs.getString("code"),
                new OwnerId(rs.getString("owner")),
                rs.getString("target_url"),
                toInstant(rs.getObject("expires_at", OffsetDateTime.class)),
                rs.getBoolean("disabled"),
                toInstant(rs.getObject("created_at", OffsetDateTime.class)),
                rs.getString("campaign"));
    }

    private static OffsetDateTime toOffset(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant toInstant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
