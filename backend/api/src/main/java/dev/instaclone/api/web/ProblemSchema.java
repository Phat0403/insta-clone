package dev.instaclone.api.web;

import dev.instaclone.common.account.FieldError;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** OpenAPI description of the problem+json bodies produced by {@link ApiExceptionHandler}; documentation only. */
@Schema(name = "Problem", requiredProperties = {"type", "title", "status"})
public record ProblemSchema(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        @Schema(description = "Present on validation and conflict problems") List<FieldError> errors) {

    public static final String MEDIA_TYPE = "application/problem+json";
}
