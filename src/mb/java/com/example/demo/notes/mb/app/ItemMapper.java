package com.example.demo.notes.mb.app;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 3절(1만 행 넣기)의 매퍼. SQL 은 resources/mb/ItemMapper.xml */
@Mapper
public interface ItemMapper {

    int insert(Item item);

    int insertAll(@Param("list") List<Item> items);
}
