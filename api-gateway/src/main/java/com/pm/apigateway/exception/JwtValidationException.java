package com.pm.apigateway.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestControllerAdvice//global exception manager for REST APIs.
public class JwtValidationException
{
    @ExceptionHandler(WebClientResponseException.Unauthorized.class)//catches token validation failures (401)
    //serverwebexchange HTTP request–response interaction between the client and the server
    public Mono<Void> handleUnauthorizedException(ServerWebExchange exchange)
    {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        return exchange.getResponse().setComplete();
    }
}
