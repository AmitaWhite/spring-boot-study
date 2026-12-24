package com.example.demo.notes.fail.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ItemMapper {
    @Insert("INSERT INTO order_item (order_id, sku) VALUES (#{orderId}, #{sku})")
    int insert(long orderId, String sku);
}
