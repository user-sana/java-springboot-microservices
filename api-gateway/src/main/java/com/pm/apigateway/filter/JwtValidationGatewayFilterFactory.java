package com.pm.apigateway.filter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component // this class is in a spring bean and mange in a spring life cycle
public class JwtValidationGatewayFilterFactory
        extends AbstractGatewayFilterFactory<Object> {
    private final WebClient webClient;
    public JwtValidationGatewayFilterFactory(WebClient.Builder webClientBuilder,
                                             @Value("${auth.service.url}") String authServiceUrl)
    {
        this.webClient = webClientBuilder.baseUrl(authServiceUrl).build();
    }
    @Override
    public GatewayFilter apply(Object config)
    {
        return (exchange,chain)->
        {
            String token = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            if(token == null || !token.startsWith("Bearer "))
            {
                exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                return exchange.getResponse().setComplete();
            }
            return webClient.get()//crete http request inside gateway and send toauth
                    .uri("/validate")//http://localhost:4005/validate
                    .header(HttpHeaders.AUTHORIZATION, token)//Attaches your JWT token in the request heade
                    .retrieve()//sends the request to the Auth Service and waits for a response
                    .toBodilessEntity()// 200 ok or 401 unauthorized
                    .then(chain.filter(exchange));//if 200 then forward nxt mcroservice or if 401 stop and sunauthorize
        };
    }
}