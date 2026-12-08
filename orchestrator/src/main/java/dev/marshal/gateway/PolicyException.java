package dev.marshal.gateway;

/** A request rejected by a named policy rule before anything executed. */
public final class PolicyException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String ruleId;

    public PolicyException(String ruleId, String message) {
        super(message);
        this.ruleId = ruleId;
    }

    public String ruleId() {
        return ruleId;
    }
}
