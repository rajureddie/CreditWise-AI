package com.example.CreditWise_AI.customer.controller;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class CustomerErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> status(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).body(new ApiError(exception.getReason(), List.of()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiError validation(MethodArgumentNotValidException exception) {
        var issues = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldIssue(error.getField().replaceFirst("^details\\.", ""), error.getDefaultMessage()))
                .toList();
        return new ApiError("Check the customer details and try again.", issues);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiError invalidBody() {
        return new ApiError("The customer details could not be read. Enter a valid date and check the other fields.", List.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.CONTENT_TOO_LARGE)
    ApiError largeUpload() {
        return new ApiError("Use a CSV file of 2 MB or smaller.", List.of());
    }

    record ApiError(String message, List<FieldIssue> issues) {}

    record FieldIssue(String field, String message) {}
}
