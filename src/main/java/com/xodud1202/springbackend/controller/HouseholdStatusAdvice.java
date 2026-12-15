package com.xodud1202.springbackend.controller;

import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Keep household 401/404 statuses ahead of the application-wide generic error handler. */
@RestControllerAdvice(assignableTypes={HouseholdAppController.class,HouseholdWebController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
class HouseholdStatusAdvice {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String,String>> handle(ResponseStatusException error){
        String message=error.getReason();
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(Map.of("message",message==null?"가계부 요청을 처리하지 못했습니다.":message));
    }
}
