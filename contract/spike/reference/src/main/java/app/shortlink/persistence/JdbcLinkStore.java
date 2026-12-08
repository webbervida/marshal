package app.shortlink.persistence;

import app.shortlink.domain.Link;
import app.shortlink.domain.LinkStore;
import java.sql.Timestamp;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcLinkStore implements LinkStore {
    private final JdbcClient jdbc;

    public JdbcLinkStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insert(Link l) {
        return jdbc.sql("INSERT INTO links(code, owner, target_url, created_at) VALUES (?,?,?,?) ON CONFLICT DO NOTHING")
                        .params(l.code(), l.owner(), l.targetUrl(), Timestamp.from(l.createdAt()))
                        .update()
                == 1;
    }

    @Override
    public Optional<Link> find(String code) {
        return jdbc.sql("SELECT code, owner, target_url, created_at FROM links WHERE code = ?")
                .param(code)
                .query((rs, i) -> new Link(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()))
                .optional();
    }
}
