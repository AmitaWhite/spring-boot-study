package com.example.demo.notes.mb.app;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 4절(N+1)의 매퍼. SQL 은 resources/mb/OrderMapper.xml */
@Mapper
public interface OrderMapper {

    /** 주문 목록 + 주문마다 주문상품을 따로 select (중첩 select, 바로 부름) */
    List<Order> findAllNested();

    /** 위와 같은데 fetchType="lazy" */
    List<Order> findAllLazy();

    /** 조인 한 번 + resultMap 으로 묶기 */
    List<Order> findAllJoin();

    /** 조인에 LIMIT 을 붙이면 */
    List<Order> findPageJoin(@Param("limit") int limit);

    List<OrderItem> findItems(@Param("orderId") long orderId);
}
