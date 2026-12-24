package com.example.demo.notes.fail.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PointMapper {
    @Insert("INSERT INTO point_log (order_id, amount) VALUES (#{orderId}, #{amount})")
    int insert(long orderId, int amount);
}
