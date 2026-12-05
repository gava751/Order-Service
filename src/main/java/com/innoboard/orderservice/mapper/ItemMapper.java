package com.innoboard.orderservice.mapper;

import com.innoboard.orderservice.domain.ItemEntity;
import com.innoboard.orderservice.dto.CreateItemRequest;
import com.innoboard.orderservice.dto.ItemResponse;
import com.innoboard.orderservice.dto.UpdateItemRequest;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.MappingTarget;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ItemMapper {

    ItemResponse toResponse(ItemEntity entity);

    @Mapping(target = "id", ignore = true)
    ItemEntity toEntity(CreateItemRequest request);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    void updateEntityFromDto(UpdateItemRequest request, @MappingTarget ItemEntity entity);
}
