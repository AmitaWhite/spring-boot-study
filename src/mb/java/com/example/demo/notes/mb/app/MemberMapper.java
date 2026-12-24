package com.example.demo.notes.mb.app;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 1절(#{} · ${})과 4절(1차 캐시)의 매퍼. SQL 은 resources/mb/MemberMapper.xml */
@Mapper
public interface MemberMapper {

    List<Member> findByNameSafe(@Param("name") String name);

    List<Member> findByNameUnsafe(@Param("name") String name);

    List<Member> searchLike(@Param("q") String q);

    List<Member> sortedSafe(@Param("column") String column);

    List<Member> sortedUnsafe(@Param("column") String column);

    Member findById(@Param("id") long id);

    int rename(@Param("id") long id, @Param("name") String name);
}
