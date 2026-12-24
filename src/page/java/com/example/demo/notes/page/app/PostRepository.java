package com.example.demo.notes.page.app;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

/** 같은 조건을 반환 타입만 달리 둘: Page(목록 + 전체 건수) · Slice(목록 + 다음이 있나) */
public interface PostRepository extends JpaRepository<Post, Long> {

    Page<Post> findByBoardId(int boardId, Pageable pageable);

    Slice<Post> findSliceByBoardId(int boardId, Pageable pageable);
}
