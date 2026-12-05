package com.innoboard.orderservice.service;

import com.innoboard.orderservice.dto.CreateItemRequest;
import com.innoboard.orderservice.dto.ItemResponse;
import com.innoboard.orderservice.dto.UpdateItemRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ItemService {

    ItemResponse create(CreateItemRequest request);

    ItemResponse getById(Long id);

    Page<ItemResponse> getAll(Pageable pageable);

    ItemResponse update(Long id, UpdateItemRequest request);

    void delete(Long id);
}
