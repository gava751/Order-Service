package com.innoboard.orderservice.client;

import com.innoboard.orderservice.config.RedisCacheConfig;
import com.innoboard.orderservice.dto.UserInfoResponse;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

@Component
public class CachedUserClient {

    private final UserClient userClient;

    public CachedUserClient(UserClient userClient) {
        this.userClient = userClient;
    }

    @Cacheable(cacheNames = RedisCacheConfig.USERS, key = "#id")
    public UserInfoResponse getUser(Long id) {
        return userClient.getUserById(id);
    }
}
