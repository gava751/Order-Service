package com.innoboard.orderservice.service.impl;

import com.innoboard.orderservice.domain.ItemEntity;
import com.innoboard.orderservice.dto.CreateItemRequest;
import com.innoboard.orderservice.dto.ItemResponse;
import com.innoboard.orderservice.dto.UpdateItemRequest;
import com.innoboard.orderservice.exception.ItemInUseException;
import com.innoboard.orderservice.exception.ItemNotFoundException;
import com.innoboard.orderservice.mapper.ItemMapper;
import com.innoboard.orderservice.repository.ItemRepository;
import com.innoboard.orderservice.repository.OrderItemRepository;
import com.innoboard.orderservice.service.ItemService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ItemServiceImpl implements ItemService {

    private final ItemRepository itemRepository;
    private final OrderItemRepository orderItemRepository;
    private final ItemMapper itemMapper;

    public ItemServiceImpl(ItemRepository itemRepository, OrderItemRepository orderItemRepository,
                           ItemMapper itemMapper) {
        this.itemRepository = itemRepository;
        this.orderItemRepository = orderItemRepository;
        this.itemMapper = itemMapper;
    }

    @Override
    @Transactional
    public ItemResponse create(CreateItemRequest request) {
        return itemMapper.toResponse(itemRepository.save(itemMapper.toEntity(request)));
    }

    @Override
    @Transactional(readOnly = true)
    public ItemResponse getById(Long id) {
        return itemMapper.toResponse(findItemOrThrow(id));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ItemResponse> getAll(Pageable pageable) {
        return itemRepository.findAll(pageable).map(itemMapper::toResponse);
    }

    @Override
    @Transactional
    public ItemResponse update(Long id, UpdateItemRequest request) {
        ItemEntity item = findItemOrThrow(id);
        itemMapper.updateEntityFromDto(request, item);
        return itemMapper.toResponse(itemRepository.save(item));
    }

    @Override
    @Transactional
    public void delete(Long id) {
        if (!itemRepository.existsById(id)) {
            throw new ItemNotFoundException(id);
        }
        if (orderItemRepository.existsByItemId(id)) {
            throw new ItemInUseException(id);
        }
        itemRepository.deleteById(id);
    }

    private ItemEntity findItemOrThrow(Long id) {
        return itemRepository.findById(id)
                .orElseThrow(() -> new ItemNotFoundException(id));
    }
}
