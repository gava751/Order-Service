package com.innoboard.orderservice.dto;

import java.time.LocalDate;

public record UserInfoResponse(
        Long id,
        String name,
        String surname,
        LocalDate birthDate,
        String email,
        Boolean active,
        boolean userInfoAvailable
) {

    public static UserInfoResponse unavailable(Long id) {
        return new UserInfoResponse(id, null, null, null, null, null, false);
    }
}
