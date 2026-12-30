# 패턴 11. 존재 확인용 COUNT(*) → EXISTS

> [README](../README.md) · **11 COUNT** · [12 정렬과 조인 순서](12-join-order-for-sort.md) · [13 먼저 집계](13-aggregate-first.md) · [14 파생 테이블](14-derived-pushdown.md) · [15 커버링](15-covering.md)

패턴 11 ~ 15는 존재 확인 · 정렬 · 집계 · 파생 테이블 · 읽는 열을 다룹니다. 공통된 질문은 "**이 쿼리는 꼭 필요한 만큼만 읽고 있나**"예요.

## 요구

> 담당자 `Clerk#000000123`이 1997년 이후 받은 주문이 **하나라도 있는지** 알려 주세요. 화면은 "있음 / 없음"만 보여 줍니다. 결과 열은 `has_row`(1 또는 0) 하나입니다.

쓸 수 있는 것: `o_clerk`에는 인덱스가 없습니다. `o_orderdate`에는 `idx_orders_date`가 있어요.

## 1. 먼저 써 보기

`/tmp/my11.sql`에 직접 써 보세요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

건수를 세고, 앱에서 `count > 0`인지 봅니다. "중복 체크", "이력이 있는지 확인" 같은 곳에 흔해요. 여기서는 비교를 위해 `> 0`까지 SQL에 넣었습니다.

```sql
SELECT COUNT(*) > 0 AS has_row
  FROM orders
 WHERE o_clerk = 'Clerk#000000123'
   AND o_orderdate >= '1997-01-01';
```

이 쿼리는 [`lab/before/11.sql`](../lab/before/11.sql)에 있어요.

</details>

## 3. 예측해 보기

이 담당자의 1997년 이후 주문은 187건입니다.

1. 187건을 세려면 몇 행을 읽을까요?
2. "있는지"만 물으면 몇 행에서 멈출 수 있을까요?
3. 조건에 맞는 주문이 **하나도 없다면** 어느 쪽이 빠를까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 11 \
  docs/notes/sql-tuning-practice/lab/before/11.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 11 — 결과: 같음 (행 순서까지)
  내 쿼리 : 1행 · 297.92 ms · 읽은 행 750000
  답안    : 1행 · 7.01 ms · 읽은 행 3280
```

"있음"을 알려고 75만 행을 다 읽었습니다. `COUNT`는 정확한 개수를 내야 하니, 187번째를 찾은 뒤에도 끝까지 읽어요. 계획은 `type: ALL`(테이블 전체)입니다.

</details>

<details><summary>힌트</summary>

필요한 것은 개수가 아니라 "하나라도 있는가"입니다. 하나를 찾는 순간 멈추는 SQL은 무엇일까요?

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 11 /tmp/my11.sql
```

"같음"이고 읽은 행이 크게 줄면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT EXISTS (SELECT 1 FROM orders
                WHERE o_clerk = 'Clerk#000000123'
                  AND o_orderdate >= '1997-01-01') AS has_row;
```

`SELECT 1 FROM orders WHERE … LIMIT 1`로 쓰고 앱에서 "행이 있는지"를 봐도 됩니다. 이 맥에서 6.67 ms, 읽은 행 3,279로 비슷했어요.

|                | 시간      | 읽은 행 |
| -------------- | --------- | ------- |
| `COUNT(*) > 0` | 297.92 ms | 750,000 |
| `EXISTS (…)`   | 7.01 ms   | 3,280   |

**왜 바뀌나:** `EXISTS`는 조건에 맞는 행을 하나 찾으면 끝납니다. 이번에는 옵티마이저가 날짜 인덱스로 1997-01-01부터 읽기 시작해서, 3,280행째에 이 담당자의 주문을 만나 멈췄어요.

**맞는 행이 없으면 사정이 다릅니다.** 없는 담당자(`Clerk#000009999`)로 바꿔 재 보면 이렇게 나와요.

|                | 결과 | 시간      | 읽은 행 |
| -------------- | ---- | --------- | ------- |
| `COUNT(*) > 0` | 0    | 287.77 ms | 750,000 |
| `EXISTS (…)`   | 0    | 357.99 ms | 180,686 |

`EXISTS`도 끝까지 찾아야 하니 빨라지지 않고, 이 데이터에서는 오히려 조금 느렸습니다. 날짜 인덱스로 18만 행을 읽으며 행마다 본문을 찾아가는 쪽을 골랐기 때문이에요. 이 노트의 바탕인 플레이북은 "그래도 `COUNT`보다 느려지지는 않는다"고 적었지만, 여기서는 그렇지 않았습니다. "없음"이 흔한 확인이라면 고친 뒤에 "없음" 쪽도 재 봐야 해요.

**주의할 것:**
- 화면에 "총 N건"을 보여 주는 페이징용 `COUNT`는 이 패턴이 아닙니다. 정확한 개수가 필요하니까요.
- "없음"까지 빠르게 하려면 인덱스가 필요합니다. 그때는 [체크리스트의 인덱스 제안](../checklist.md#2-dba에게-인덱스-제안하기)으로 넘어가요. 이 쿼리에 `(o_clerk, o_orderdate)` 인덱스가 있으면 187행만 읽고 0.37 ms에 끝났습니다.

</details>

## 할 수 있다

- [ ] 앱에서 `count > 0`으로만 쓰는 `COUNT` 쿼리를 찾아 `EXISTS`나 `LIMIT 1`로 바꿀 수 있다.
- [ ] 맞는 행이 없을 때는 `EXISTS`도 끝까지 읽는다는 것을 알고, 그 경우도 잴 수 있다.
- [ ] 정확한 개수가 필요한 `COUNT`와 존재 확인을 구분할 수 있다.

## 다음

[패턴 12](12-join-order-for-sort.md) — 조인 결과를 정렬해 몇 건만 보여 줄 때.
