package app.shortlink.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory {@link LinkStore} fake for the split link-service tests. Records every call, can force insert outcomes
 * and can simulate a concurrent request between the idempotency lookup and the insert.
 */
final class InMemoryLinkStore implements LinkStore {

    final Map<String, Link> links = new LinkedHashMap<>();
    final Map<String, IdempotentCreate> idempotency = new LinkedHashMap<>();
    final List<Link> attempted = new ArrayList<>();
    final List<IdempotencyClaim> attemptedClaims = new ArrayList<>();
    final List<String> disabledCodes = new ArrayList<>();
    final Deque<InsertOutcome> forcedOutcomes = new ArrayDeque<>();
    /** When set, every insert answers this outcome and stores nothing. */
    InsertOutcome alwaysOutcome;
    /** Runs once, inside the next insert, before the insert itself (simulates a racing request). */
    Runnable beforeNextInsert;

    int idempotencyLookups;
    int codeLookups;
    int ownerLookups;

    @Override
    public InsertOutcome insert(Link link, IdempotencyClaim claim) {
        if (beforeNextInsert != null) {
            Runnable race = beforeNextInsert;
            beforeNextInsert = null;
            race.run();
        }
        attempted.add(link);
        attemptedClaims.add(claim);
        if (alwaysOutcome != null) {
            return alwaysOutcome;
        }
        if (!forcedOutcomes.isEmpty()) {
            return forcedOutcomes.poll();
        }
        if (links.containsKey(link.code())) {
            return InsertOutcome.CODE_TAKEN;
        }
        if (claim != null && idempotency.containsKey(idemKey(claim.owner(), claim.key()))) {
            return InsertOutcome.IDEMPOTENCY_KEY_TAKEN;
        }
        links.put(link.code(), link);
        if (claim != null) {
            idempotency.put(idemKey(claim.owner(), claim.key()), new IdempotentCreate(claim.requestHash(), link));
        }
        return InsertOutcome.INSERTED;
    }

    /** Stores a link directly (as a previous or concurrent request would). */
    void put(Link link) {
        links.put(link.code(), link);
    }

    /** Stores a link plus its Idempotency-Key directly (as a previous or concurrent request would). */
    void putIdempotent(OwnerId owner, String key, String requestHash, Link link) {
        links.put(link.code(), link);
        idempotency.put(idemKey(owner, key), new IdempotentCreate(requestHash, link));
    }

    @Override
    public Optional<IdempotentCreate> findIdempotent(OwnerId owner, String idempotencyKey) {
        idempotencyLookups++;
        return Optional.ofNullable(idempotency.get(idemKey(owner, idempotencyKey)));
    }

    @Override
    public Optional<Link> findByCode(String code) {
        codeLookups++;
        return Optional.ofNullable(links.get(code));
    }

    @Override
    public List<Link> findByOwner(OwnerId owner) {
        ownerLookups++;
        return links.values().stream().filter(l -> l.isOwnedBy(owner)).toList();
    }

    @Override
    public void disable(String code) {
        disabledCodes.add(code);
        links.computeIfPresent(
                code, (c, l) -> new Link(l.code(), l.owner(), l.url(), l.expiresAt(), true, l.createdAt()));
    }

    private static String idemKey(OwnerId owner, String key) {
        return owner.value() + "\u0000" + key;
    }
}
