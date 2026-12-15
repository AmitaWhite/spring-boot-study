package com.example.demo.notes.cache.app;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 흔한 서비스 코드처럼 MyBatis 매퍼로 조회 · 저장한다(실험이라 XML 대신 애너테이션). */
@Mapper
public interface ProductMapper {

    @Select("SELECT id, name, price, stock, category, version, updated_at FROM products WHERE id = #{id}")
    Product findById(long id);

    @Select("SELECT id, name, price, stock, category, version, updated_at FROM products WHERE category = #{category} "
            + "ORDER BY id LIMIT #{limit}")
    List<Product> findByCategory(@Param("category") String category, @Param("limit") int limit);

    /** 재계산이 오래 걸리는 조회 흉내: SLEEP 뒤에 행을 돌려준다(SLEEP 은 0 을 돌려준다). */
    @Select("SELECT id, name, price + SLEEP(#{sec}) AS price, stock, category, version, updated_at "
            + "FROM products WHERE id = #{id}")
    Product findSlow(@Param("id") long id, @Param("sec") double sec);

    @Update("UPDATE products SET price = #{price}, version = version + 1, updated_at = NOW(6) WHERE id = #{id}")
    int updatePrice(@Param("id") long id, @Param("price") int price);

    @Update("UPDATE products SET price = #{price}, version = #{version}, updated_at = NOW(6) WHERE id = #{id}")
    int setPriceVersion(@Param("id") long id, @Param("price") int price, @Param("version") long version);
}
