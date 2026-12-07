package com.ticketflow.eventservice.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;

import java.time.Instant;

@RestControllerAdvice
public class EventErrors {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorResponse> handleStatus(ResponseStatusException error, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
        String message = error.getReason() == null ? status.getReasonPhrase() : error.getReason();
        return ResponseEntity.status(status).headers(error.getHeaders())
                .body(new ErrorResponse(status.name(), message, Instant.now(), request.getRequestURI()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class})
    ResponseEntity<ErrorResponse> handleInvalidRequest(Exception error, HttpServletRequest request) {
        return ResponseEntity.badRequest().body(new ErrorResponse(
                "BAD_REQUEST", "Paramètres ou corps de requête invalides.", Instant.now(), request.getRequestURI()
        ));
    }

    record ErrorResponse(String code, String message, Instant timestamp, String path) {
    }
}
