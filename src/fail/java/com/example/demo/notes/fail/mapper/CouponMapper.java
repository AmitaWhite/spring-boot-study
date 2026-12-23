package com.example.demo.notes.fail.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CouponMapper {
    /** 안 쓴 쿠폰만 쓴 것으로 바꾼다. 바뀐 행 수를 돌려준다. */
    @Update("UPDATE coupon SET used = 1 WHERE code = #{code} AND used = 0")
    int markUsed(String code);
}
