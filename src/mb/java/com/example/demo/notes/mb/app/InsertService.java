package com.example.demo.notes.mb.app;

import java.util.List;

import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 2절: 1만 행을 넣는 네 가지 방법. 모두 트랜잭션 하나다. */
@Service
public class InsertService {

    private final ItemMapper mapper;
    private final ItemMapper batchMapper;

    public InsertService(ItemMapper mapper, SqlSessionFactory factory) {
        this.mapper = mapper;
        // BATCH 실행기로 도는 매퍼. 같은 트랜잭션 안에서 SIMPLE 매퍼와 섞어 쓰면 예외가 난다.
        this.batchMapper = new SqlSessionTemplate(factory, ExecutorType.BATCH).getMapper(ItemMapper.class);
    }

    /** (a) 한 줄씩 insert 를 n번 */
    @Transactional
    public void loop(List<Item> items) {
        for (Item it : items) {
            mapper.insert(it);
        }
    }

    /** (b) &lt;foreach&gt; 로 VALUES 여러 행. chunk 행씩 나눠 한 문장씩 */
    @Transactional
    public void foreach(List<Item> items, int chunk) {
        for (int i = 0; i < items.size(); i += chunk) {
            mapper.insertAll(items.subList(i, Math.min(items.size(), i + chunk)));
        }
    }

    /** (c) · (d) BATCH 실행기: 모았다가 커밋 직전에 한꺼번에 보낸다 */
    @Transactional
    public void batch(List<Item> items) {
        for (Item it : items) {
            batchMapper.insert(it);
        }
    }
}
