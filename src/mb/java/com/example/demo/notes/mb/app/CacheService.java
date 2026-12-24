package com.example.demo.notes.mb.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 5절: 같은 select 두 번 사이에 between 을 끼운다.
 * 돌려주는 것: [첫 번째 이름, 두 번째 이름, 두 객체가 같은 인스턴스인가]
 */
@Service
public class CacheService {

    private final MemberMapper mapper;

    public CacheService(MemberMapper mapper) {
        this.mapper = mapper;
    }

    /** 트랜잭션 안 (MySQL 기본 격리 수준 REPEATABLE READ) */
    @Transactional
    public Object[] inTx(Runnable between) {
        return twice(between);
    }

    /** 트랜잭션 안, 격리 수준 READ COMMITTED (DB 는 매번 최신 커밋을 보여 준다) */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object[] inTxRc(Runnable between) {
        return twice(between);
    }

    /** 트랜잭션 없이: 매퍼 호출마다 SqlSession 이 새로 열리고 닫힌다 */
    public Object[] noTx(Runnable between) {
        return twice(between);
    }

    /** 트랜잭션 안에서 두 select 사이에 같은 세션으로 다른 행(id=2)을 update */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object[] updateBetween(Runnable between) {
        Member a = mapper.findById(1);
        String first = a.getName();
        between.run();
        mapper.rename(2, "lee-x");
        Member b = mapper.findById(1);
        return new Object[] {first, b.getName(), a == b};
    }

    /** 위와 같은데 기본 격리 수준(REPEATABLE READ) */
    @Transactional
    public Object[] updateBetweenRr(Runnable between) {
        Member a = mapper.findById(1);
        String first = a.getName();
        between.run();
        mapper.rename(2, "lee-x");
        Member b = mapper.findById(1);
        return new Object[] {first, b.getName(), a == b};
    }

    /** 첫 번째 결과 객체의 이름을 바꾸고 다시 select 하면 */
    @Transactional
    public Object[] mutate() {
        Member a = mapper.findById(1);
        String first = a.getName();
        a.setName("바꿈");
        Member b = mapper.findById(1);
        return new Object[] {first, b.getName(), a == b};
    }

    private Object[] twice(Runnable between) {
        Member a = mapper.findById(1);
        String first = a.getName();
        between.run();
        Member b = mapper.findById(1);
        return new Object[] {first, b.getName(), a == b};
    }
}
