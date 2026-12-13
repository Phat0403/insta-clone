package dev.instaclone.api.web;

import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Single place that turns exceptions into RFC 9457 problem+json. The base class already maps
 * every Spring MVC exception (unknown path, bad method, validation) to a ProblemDetail; feature
 * changes add handlers for their own exceptions here.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
}
