package com.innoboard.orderservice.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GlobalExceptionHandler handlers not covered by API tests")
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private MockHttpServletRequest request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        return request;
    }

    @Test
    @DisplayName("item in use maps to 409 with the item id")
    void itemInUseMapsToConflict() {
        ResponseEntity<ErrorResponse> response = handler.handleItemInUse(new ItemInUseException(3L),
                request("/api/items/3"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().message())
                .isEqualTo("Item with id=3 is used in orders and cannot be deleted");
        assertThat(response.getBody().path()).isEqualTo("/api/items/3");
    }

    @Test
    @DisplayName("invalid bearer token maps to 401 with a neutral message")
    void invalidBearerTokenMapsTo401() {
        ResponseEntity<ErrorResponse> response = handler.handleInvalidBearerToken(
                new InvalidBearerTokenException("Missing user_id claim"), request("/api/orders"));

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody().message()).isEqualTo("Invalid or missing token");
    }

    @Test
    @DisplayName("DataIntegrityViolationException maps to neutral 409")
    void dataIntegrityMapsToNeutralConflict() {
        ResponseEntity<ErrorResponse> response = handler.handleDataIntegrity(
                new DataIntegrityViolationException("uq_credentials_username"),
                request("/api/orders"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().message()).isEqualTo("Resource violates a data constraint");
        assertThat(response.getBody().path()).isEqualTo("/api/orders");
    }

    @Test
    @DisplayName("ConstraintViolationException maps to 400")
    void constraintViolationMapsToBadRequest() {
        ResponseEntity<ErrorResponse> response = handler.handleConstraintViolation(
                new jakarta.validation.ConstraintViolationException("bad parameter", java.util.Set.of()),
                request("/api/orders"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().message()).isEqualTo("bad parameter");
    }

    @Test
    @DisplayName("unsupported method maps to 405")
    void methodNotSupportedMapsTo405() {
        ResponseEntity<ErrorResponse> response = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("DELETE"), request("/api/orders/1"));

        assertThat(response.getStatusCode().value()).isEqualTo(405);
    }

    @Test
    @DisplayName("unknown resource maps to neutral 404")
    void noResourceMapsTo404() {
        ResponseEntity<ErrorResponse> response = handler.handleNoResource(
                new NoResourceFoundException(HttpMethod.GET, "/unknown", ""), request("/unknown"));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody().message()).isEqualTo("No such resource");
    }

    @Test
    @DisplayName("ResponseStatusException keeps its status and reason")
    void responseStatusExceptionKeepsStatus() {
        ResponseEntity<ErrorResponse> response = handler.handleResponseStatus(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bad request"), request("/api/orders"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().message()).isEqualTo("Bad request");
    }

    @Test
    @DisplayName("type mismatch maps to 400 with parameter name")
    void typeMismatchMapsToBadRequest() {
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                "x", Long.class, "id", null, new NumberFormatException("x"));

        ResponseEntity<ErrorResponse> response = handler.handleTypeMismatch(ex, request("/api/orders/id"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().message()).isEqualTo("Invalid value for parameter 'id'");
    }

    @Test
    @DisplayName("property reference maps to 400 with property name")
    void propertyReferenceMapsToBadRequest() {
        PropertyReferenceException ex = new PropertyReferenceException(
                "notAField",
                org.springframework.data.core.TypeInformation.of(
                        com.innoboard.orderservice.domain.OrderEntity.class),
                List.of());

        ResponseEntity<ErrorResponse> response = handler.handlePropertyReference(ex, request("/api/orders"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().message()).isEqualTo("Invalid sort or filter parameter 'notAField'");
    }

    @Test
    @DisplayName("unexpected exception maps to 500")
    void unexpectedExceptionMapsTo500() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new IllegalStateException("boom"), request("/api/orders"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().message()).isEqualTo("Internal server error");
    }

    @Test
    @DisplayName("domain exceptions map to their codes")
    void domainExceptionsMapToTheirCodes() {
        assertThat(handler.handleOrderNotFound(new OrderNotFoundException(1L), request("/r"))
                .getStatusCode().value()).isEqualTo(404);
        assertThat(handler.handleUserNotFound(new UserNotFoundException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(404);
        assertThat(handler.handleItemNotFound(new ItemNotFoundException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(404);
        assertThat(handler.handleItemNotFound(new ItemNotFoundException(1L), request("/r")).getBody().message())
                .isEqualTo("Item with id=1 not found");
        assertThat(handler.handleItemInUse(new ItemInUseException(1L), request("/r"))
                .getStatusCode().value()).isEqualTo(409);
        assertThat(handler.handleInvalidBearerToken(new InvalidBearerTokenException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(401);
        assertThat(handler.handleOrderNotModifiable(new OrderNotModifiableException(1L, "PAID"), request("/r"))
                .getStatusCode().value()).isEqualTo(409);
        assertThat(handler.handleAccessDenied(new AccessDeniedException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(handler.handleUserServiceUnavailable(new UserServiceUnavailableException(), request("/r"))
                .getStatusCode().value()).isEqualTo(503);
        assertThat(handler.handleMediaTypeNotSupported(new HttpMediaTypeNotSupportedException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(415);
    }
}
