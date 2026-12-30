# SQL 튜닝 연습 — TPC-H 데이터로 읽고, 고쳐 보고, 재 보기

인덱스를 새로 만들 권한이 없어도 SQL만 고쳐서 얻을 수 있는 효과는 큽니다. 이 노트는 그 방법을 **직접 해 보며** 익히는 연습장이에요. 바탕은 별도로 정리해 둔 "MySQL 8 쿼리 튜닝 플레이북"의 15가지 패턴입니다. 다만 숫자는 플레이북 것을 옮기지 않고, 이 노트의 환경에서 모두 다시 잽니다.

> **먼저 읽으면 좋은 것** — 엔진이 쿼리를 어떻게 실행하는지는 [MySQL 쿼리 튜닝 노트](../mysql-query-tuning/README.md)가 다룹니다. 이 노트는 그 위에서 하는 연습이에요. 실행 계획(`EXPLAIN`)이 처음이라면 그 노트의 [labs/01](../mysql-query-tuning/labs/01-explain.md)을 먼저 보면 편합니다.

## 구성

**1부 튜토리얼 — 데이터를 고르고, 띄우고, 읽기**

| 장                                                   | 내용                                                                               | 상태 |
| ---------------------------------------------------- | ---------------------------------------------------------------------------------- | ---- |
| [01 데이터셋 고르기](tutorial/01-datasets.md)        | 연습용 · 연구용 데이터셋 지도, 고르는 기준, 라이선스                               | 있음 |
| [02 세팅](tutorial/02-setup.md)                      | TPC-H 데이터 만들기, MySQL에 넣기, 손본 것, `check.sh` 쓰는 법                     | 있음 |
| [03 엔티티 · 릴레이션 분석](tutorial/03-entities.md) | 키 찾기, 이름으로 추측하고 값으로 확인하는 관계, 1:N · N:M, ERD, 그레인            | 있음 |
| [04 테이블 특성 분석](tutorial/04-profile.md)        | 크기 · NULL · 분포와 치우침 · 선택도와 추정 · 조인으로 부푸는 합계 · 타입과 문자셋 | 있음 |

**2부 패턴 연습 — 한 데이터셋에서 15가지 패턴**

패턴마다 같은 순서로 따라갑니다.

1. 자연어로 된 요구를 읽습니다.
2. 먼저 떠오르는 쿼리를 직접 씁니다.
3. 흔히 먼저 쓰는 쿼리를 펼쳐 보고, 결과와 시간을 예측합니다.
4. 돌려 보고 문제를 찾습니다. 힌트는 접혀 있어요.
5. 고쳐 씁니다. `check.sh`로 결과가 같은지, 얼마나 덜 읽는지 확인합니다.
6. 답안을 펼쳐 내 것과 비교합니다.

| 패턴                                                                               | 묶음                                            | 고치기 전 → 후 (읽은 행) | 상태 |
| ---------------------------------------------------------------------------------- | ----------------------------------------------- | ------------------------ | ---- |
| [01 인덱스 열에 함수 → 범위 조건](patterns/01-function-on-column.md)               | 인덱스를 못 타게 만드는 WHERE                   | 750,000 → 9,510          | 있음 |
| [02 문자열 열을 숫자와 비교 → 타입과 모양 맞추기](patterns/02-string-vs-number.md) | 〃                                              | 750,000 → 1              | 있음 |
| [03 문자셋이 다른 조인 → 변환을 반대쪽으로](patterns/03-charset-join.md)           | 〃                                              | 122,362 → 10,314         | 있음 |
| [04 여러 테이블에 걸친 OR → UNION](patterns/04-or-to-union.md)                     | 〃                                              | 1,477,828 → 45           | 있음 |
| [05 IFNULL 선택 조건 → 동적 SQL](patterns/05-ifnull-to-dynamic.md)                 | 〃                                              | 295,092 → 6              | 있음 |
| [06 NOT IN (서브쿼리) → NOT EXISTS](patterns/06-not-in-null.md)                    | 서브쿼리 · 그룹별 1건 · 페이징                  | 0행(틀림) → 4,975행      | 있음 |
| [07 JOIN + DISTINCT → EXISTS](patterns/07-distinct-to-exists.md)                   | 〃                                              | 245,309 → 97,712         | 있음 |
| [08 스칼라 서브쿼리 → LATERAL (반례 포함)](patterns/08-scalar-subquery.md)         | 〃                                              | 133,246 → 77,972         | 있음 |
| [09 그룹별 최신 1건](patterns/09-latest-per-group.md)                              | 〃                                              | 2,006행(틀림) → 2,000행  | 있음 |
| [10 큰 OFFSET → 키셋 페이징](patterns/10-offset-to-keyset.md)                      | 〃                                              | 1,250,020 → 20           | 있음 |
| [11 존재 확인용 COUNT(*) → EXISTS](patterns/11-count-to-exists.md)                 | 존재 확인 · 정렬 · 집계 · 파생 테이블 · 읽는 열 | 750,000 → 3,280          | 있음 |
| [12 조인 결과 정렬 → 정렬 열의 테이블부터](patterns/12-join-order-for-sort.md)     | 〃                                              | 219,133 → 175            | 있음 |
| [13 조인 후 집계 → 먼저 집계](patterns/13-aggregate-first.md)                      | 〃                                              | 132,509 → 30 (덜 셈)     | 있음 |
| [14 파생 테이블 바깥 조건 → 안쪽에 직접](patterns/14-derived-pushdown.md)          | 〃                                              | 750,001 → 1 (덜 셈)      | 있음 |
| [15 SELECT * → 필요한 열만 (커버링)](patterns/15-covering.md)                      | 〃                                              | 785,082 → 146,009        | 있음 |

읽은 행(결과가 틀리는 패턴은 행 수)은 표에 미리 적어 두었지만, 패턴을 풀 때는 예측을 먼저 해 보고 나서 보세요. 패턴 안의 시간은 이 맥에서 잰 값이라 기계마다 다릅니다. "덜 셈"은 파생 테이블 안에서 읽은 행이 빠진 숫자라는 뜻이에요([02 세팅 6절](tutorial/02-setup.md#6-checksh-쓰는-법)).

**마무리 — [체크리스트](checklist.md)**: 느린 쿼리를 받았을 때 보는 순서, DBA에게 인덱스를 제안하는 틀, 보이지 않는 인덱스로 효과를 재는 법, 복합 인덱스의 열 순서.

## 빠르게 시작하기

레포 루트에서 실행합니다. 자세한 설명은 [02 세팅](tutorial/02-setup.md)에 있어요.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh up     # MySQL 8.0 (포트 3311)
bash docs/notes/sql-tuning-practice/lab/lab.sh gen    # TPC-H SF 0.5 만들기
bash docs/notes/sql-tuning-practice/lab/lab.sh load   # 넣기 + 손보기
bash docs/notes/sql-tuning-practice/lab/lab.sh sql    # 접속
```

## 데이터에 대해

- 데이터는 [tpchgen-cli](https://github.com/datafusion-contrib/tpcgen-rs)(Apache-2.0)로 이 맥에서 만듭니다. 레포에는 데이터 파일을 넣지 않아요.
- 연습에 필요한 모양 몇 가지는 스크립트로 더했습니다. 무엇을 왜 바꿨는지는 [02 세팅의 "손본 것"](tutorial/02-setup.md#4-손본-것)에 모두 있습니다.
- 이 노트의 데이터는 TPC-H 생성기로 만들었지만, 잰 시간은 TPC-H 벤치마크 결과가 아니며 TPC 벤치마크 결과와 비교할 수 없습니다. 같은 쿼리를 고치기 전과 후로 비교하는 데만 씁니다.

## 폴더

```text
sql-tuning-practice/
├── README.md          이 문서
├── tutorial/          1부 튜토리얼
├── patterns/          2부 패턴 연습 (패턴마다 한 편)
└── lab/
    ├── lab.sh         띄우기 · 만들기 · 넣기 · 접속 · 맞춰 보기
    ├── check.sh       내 쿼리를 답안과 맞춰 보기
    ├── docker-compose.yml · my.cnf
    ├── sql/           01 테이블 · 02 넣기 · 03 손보기
    │   └── tutorial/  튜토리얼에서 돌리는 조회 (lab.sh run 이름)
    ├── before/        패턴별 고치기 전 쿼리 (펼쳐 본 뒤 check에 넣습니다)
    ├── answers/       패턴별 답안 (먼저 풀고 나서 여세요)
    └── data/          생성기가 만든 파일 (레포에 넣지 않음)
```
