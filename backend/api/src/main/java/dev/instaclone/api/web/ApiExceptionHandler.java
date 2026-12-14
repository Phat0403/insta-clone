package dev.instaclone.api.web;

import dev.instaclone.common.page.InvalidPageException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Single place that turns exceptions into RFC 9457 problem+json. The base class already maps
 * every Spring MVC exception (unknown path, bad method, unreadable body) to a ProblemDetail;
 * domain errors are thrown as {@link ApiProblem}.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(InvalidPageException.class)
    ResponseEntity<ProblemDetail> handleInvalidPage(InvalidPageException e) {
        return handleApiProblem(e.kind() == InvalidPageException.Kind.CURSOR
                ? ApiProblem.invalidCursor(e.getMessage())
                : ApiProblem.invalidPageSize(e.getMessage()));
    }

    @ExceptionHandler(ApiProblem.class)
    ResponseEntity<ProblemDetail> handleApiProblem(ApiProblem problem) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(problem.status(), problem.getMessage());
        body.setType(problem.type());
        body.setTitle(problem.title());
        if (!problem.fieldErrors().isEmpty()) {
            body.setProperty("errors", problem.fieldErrors());
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.status(problem.status());
        if (problem.retryAfter() != null) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, problem.retryAfter().toSeconds())));
        }
        return response.body(body);
    }
}
