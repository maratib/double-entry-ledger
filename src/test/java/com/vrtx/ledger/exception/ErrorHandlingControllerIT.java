package com.vrtx.ledger.exception;

import com.vrtx.ledger.BaseIT;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.ExchangeResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;

@Import(ErrorHandlingControllerIT.TestController.class)
public class ErrorHandlingControllerIT extends BaseIT {

    @RestController
    public static class TestController {

        public record DummyDto(@NotBlank(message = "name cannot be blank") String name) {}

        @GetMapping("/test-error")
        public void throwException() {
            throw new RuntimeException("Generic test exception");
        }

        @PostMapping("/test-validation")
        public void triggerValidation(@Valid @RequestBody DummyDto dto) {
        }
    }

    @Test
    void shouldHandleGenericException() {
        ErrorResponse response = restTestClient
                .get()
                .uri("/test-error")
                .exchange()
                .expectStatus()
                .is5xxServerError()
                .returnResult(ErrorResponse.class)
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(response.error()).isEqualTo("Internal Server Error");
        assertThat(response.message()).isEqualTo("An unexpected error occurred");
        assertThat(response.timestamp()).isNotNull();
    }

    @Test
    void shouldHandleValidationException() {
        ExchangeResult exchangeResult = restTestClient
                .post()
                .uri("/test-validation")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":\"\"}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .returnResult();

        String responseJson = new String(exchangeResult.getResponseBodyContent());
        assertThat(responseJson).contains("Validation Error");
        assertThat(responseJson).contains("name cannot be blank");
    }
}
