package dev.swirlit.indezy.exception;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorResponseTest {

    @Test
    void coversNullAndNonNullValidationErrorsInAccessorsAndBuilder() {
        ErrorResponse empty = new ErrorResponse();
        assertThat(empty.getValidationErrors()).isEmpty();

        empty.setValidationErrors(null);
        assertThat(empty.getValidationErrors()).isEmpty();

        empty.setValidationErrors(Map.of("email", "invalid"));
        assertThat(empty.getValidationErrors()).containsEntry("email", "invalid");

        ErrorResponse builtNull = ErrorResponse.builder()
            .timestamp(LocalDateTime.of(2026, 10, 15, 10, 0))
            .status(400)
            .error("Bad Request")
            .message("Invalid")
            .path("/api/test")
            .validationErrors(null)
            .build();
        assertThat(builtNull.getValidationErrors()).isEmpty();

        ErrorResponse builtWithMap = ErrorResponse.builder()
            .validationErrors(Map.of("field", "required"))
            .build();
        assertThat(builtWithMap.getValidationErrors()).containsEntry("field", "required");

        ErrorResponse builtUnset = ErrorResponse.builder().status(500).build();
        assertThat(builtUnset.getValidationErrors()).isEmpty();
    }
}
