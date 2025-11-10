package com.pm.authservice.dto;

public class LoginResponseDTO {
    private final String token;
//Constructor → stores the token.
    public LoginResponseDTO(String token) {
        this.token = token;
    }
//Getter → allows Spring to read and send the token as JSON.
    public String getToken() {
        return token;
    }
}
