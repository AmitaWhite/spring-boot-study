package com.example.demo.notes.fail.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

/** zero 실험 — mapper 반환값이 언제 0 이 되나 */
@Mapper
public interface ZeroMapper {

    @Insert("INSERT INTO coupon (code, used) VALUES (#{code}, 0)")
    int insert(String code);

    /** 없을 때만 넣는다 */
    @Insert("INSERT INTO coupon (code, used) SELECT #{code}, 0 FROM DUAL"
            + " WHERE NOT EXISTS (SELECT 1 FROM coupon WHERE code = #{code})")
    int insertIfAbsent(String code);

    @Update("UPDATE coupon SET used = #{used} WHERE code = #{code}")
    int setUsed(String code, int used);

    /** 반환 타입만 boolean 으로 바꾼 같은 UPDATE */
    @Update("UPDATE coupon SET used = #{used} WHERE code = #{code}")
    boolean setUsedBool(String code, int used);
}
