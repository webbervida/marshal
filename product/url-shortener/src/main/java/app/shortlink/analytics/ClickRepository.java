package app.shortlink.analytics;

import app.shortlink.domain.ClickEvent;
import java.util.List;

/** Stores batches of clicks; used by {@link ClickBatchWriter}. */
public interface ClickRepository {

    /** Inserts all clicks in one batched write. Throws on failure; the caller counts the batch as dropped. */
    void insertBatch(List<ClickEvent> clicks);
}
