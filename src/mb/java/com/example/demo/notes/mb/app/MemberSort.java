package com.example.demo.notes.mb.app;

/**
 * 2-3절: ORDER BY 자리의 허용 목록(화이트리스트).
 * 사용자 입력은 키로만 받고, SQL 조각은 이 enum 안에 코드로 박아 둔다. 목록에 없으면 거절한다.
 */
public enum MemberSort {
    NAME("name"),
    AGE("age"),
    NEWEST("id DESC");

    private final String sql;

    MemberSort(String sql) {
        this.sql = sql;
    }

    public String sql() {
        return sql;
    }

    public static MemberSort from(String input) {
        for (MemberSort s : values()) {
            if (s.name().equalsIgnoreCase(input)) {
                return s;
            }
        }
        throw new IllegalArgumentException("정렬 기준이 아니다: " + input);
    }
}
