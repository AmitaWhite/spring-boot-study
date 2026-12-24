package com.example.demo.notes.fail.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface OrderMapper {
    @Insert("INSERT INTO orders (id, memo) VALUES (#{id}, #{memo})")
    int insert(long id, String memo);
}
