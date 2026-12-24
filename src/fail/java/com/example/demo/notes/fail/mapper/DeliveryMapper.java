package com.example.demo.notes.fail.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DeliveryMapper {
    @Insert("INSERT INTO delivery (order_id, addr) VALUES (#{orderId}, #{addr})")
    int insert(long orderId, String addr);
}
