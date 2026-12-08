package app.shortlink.common;

import app.shortlink.domain.AliasTakenException;
import app.shortlink.domain.CodeSpaceExhaustedException;
import app.shortlink.domain.FeatureDisabledException;
import app.shortlink.domain.IdempotencyConflictException;
import app.shortlink.domain.InvalidInputException;
import app.shortlink.domain.LinkGoneException;
import app.shortlink.domain.LinkNotFoundException;
import app.shortlink.domain.NotOwnerException;
import app.shortlink.domain.RateLimitedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * All API errors are RFC 9457 Problem Details. Add a handler here for each new exception type;
 * never return ad-hoc error bodies from controllers. Details carry no request data.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(BadRequestException.class)
    ProblemDetail badRequest(BadRequestException e) {
        return problem(HttpStatus.BAD_REQUEST, "bad-request", "Bad request", e.getMessage());
    }

    @ExceptionHandler(InvalidInputException.class)
    ProblemDetail invalidInput(InvalidInputException e) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request", e.getMessage());
    }

    @ExceptionHandler(NotOwnerException.class)
    ProblemDetail notOwner(NotOwnerException e) {
        return problem(HttpStatus.FORBIDDEN, "forbidden", "Forbidden", e.getMessage());
    }

    @ExceptionHandler(LinkNotFoundException.class)
    ProblemDetail notFound(LinkNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "not-found", "Not found", e.getMessage());
    }

    /** A switched-off feature looks like an unknown route: the same 404 not-found problem. */
    @ExceptionHandler(FeatureDisabledException.class)
    ProblemDetail featureDisabled(FeatureDisabledException e) {
        return problem(HttpStatus.NOT_FOUND, "not-found", "Not found", e.getMessage());
    }

    @ExceptionHandler(LinkGoneException.class)
    ProblemDetail gone(LinkGoneException e) {
        return switch (e.reason()) {
            case EXPIRED -> problem(HttpStatus.GONE, "link-expired", "Link expired", e.getMessage());
            case DISABLED -> problem(HttpStatus.GONE, "link-disabled", "Link disabled", e.getMessage());
        };
    }

    @ExceptionHandler(AliasTakenException.class)
    ProblemDetail aliasTaken(AliasTakenException e) {
        return problem(HttpStatus.CONFLICT, "alias-taken", "Alias taken", e.getMessage());
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    ProblemDetail idempotencyConflict(IdempotencyConflictException e) {
        return problem(HttpStatus.CONFLICT, "idempotency-conflict", "Idempotency-Key conflict", e.getMessage());
    }

    @ExceptionHandler(RateLimitedException.class)
    ResponseEntity<ProblemDetail> rateLimited(RateLimitedException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
                .body(problem(HttpStatus.TOO_MANY_REQUESTS, "rate-limited", "Too many requests", e.getMessage()));
    }

    @ExceptionHandler(CodeSpaceExhaustedException.class)
    ProblemDetail codeSpaceExhausted(CodeSpaceExhaustedException e) {
        log.warn("Code generation exhausted its attempts");
        return unavailable();
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail dataAccess(DataAccessException e) {
        log.warn("Database access failed: {}", e.getClass().getSimpleName());
        return unavailable();
    }

    /** Anything unexpected: 500 Problem Details; only the exception class is logged, never request data. */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unhandled exception: {}", e.getClass().getName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal server error", "Unexpected error");
    }

    /** Malformed or unreadable JSON body: 400 like every other invalid create request. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = problem(
                HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request", "The request body is not valid JSON");
        return handleExceptionInternal(ex, body, headers, HttpStatus.BAD_REQUEST, request);
    }

    /**
     * Every framework-generated error (405, 406, 415, 404 for unmapped routes, missing parameters, ...) goes through
     * here: give it a {@code urn:shortlink:problem:<slug>} type and a title, so no error is left as about:blank.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ProblemDetail pd = body instanceof ProblemDetail p ? p : ProblemDetail.forStatus(statusCode);
        ProblemTypes.complete(pd, statusCode.value());
        return super.handleExceptionInternal(ex, pd, headers, statusCode, request);
    }

    private static ProblemDetail unavailable() {
        return problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "unavailable",
                "Service unavailable",
                "The service is temporarily unavailable");
    }

    private static ProblemDetail problem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(ProblemTypes.type(slug));
        pd.setTitle(title);
        return pd;
    }
}
