# MyBatis는 DB에 무엇을 보내나 — #{} · ${} · 대량 insert · N+1 · 1차 캐시

> **실무 노트** — [JPA 성능 노트](../jpa/concept.md)의 [N+1(5-2절)](../jpa/concept.md#5-2-n1--목록-1번--하나씩-n번)과 [1만 건 INSERT(8절)](../jpa/concept.md#8-1만-건-insert--배치와-identity)가 던진 "쿼리가 몇 번 나가는가"를 MyBatis로 다시 묻는다. 매퍼 한 줄이 서버에 **무엇을 몇 번** 보내는지 잰다. 바탕은 [기초 05 8-1절](../basics/05-database.md#8-1-jdbc--맨-아래-표준)(JDBC와 `?` 자리표시자)이다. 1년 차 추천 경로에는 없다. MyBatis로 쓴 코드를 PR로 올리거나 리뷰할 때 본다.

검색창에 `' OR '1'='1`을 넣는다. 같은 검색 매퍼를 `#{}`(자리표시자, PreparedStatement 파라미터)로 쓴 것과 `${}`(문자열 치환)로 쓴 것은 각각 몇 행을 돌려줄까? 서버는 `?`가 든 SQL을 받을까?
1만 행을 넣는다. 한 줄씩 1만 번, `<foreach>` 한 문장, BATCH 실행기(`ExecutorType.BATCH`) 중 무엇이 빠를까? 몇 배 차이일까?
주문 100개를 주문상품과 함께 읽는다. select는 몇 번 나갈까? `fetchType="lazy"`로 바꾸면 언제 나갈까?
트랜잭션 안에서 같은 select를 두 번 하는 사이에 다른 커넥션이 그 행을 바꾸고 커밋한다. 두 번째 select는 무엇을 볼까?

모두 MyBatis가 **SQL을 어떻게 만들고, 언제 · 몇 번 보내는지**의 문제다. 매퍼 XML만 봐서는 답이 안 나온다. 이 노트는 MySQL 서버 쪽에서 센다. 서버가 받은 문장을 그대로 남기는 [general log](https://dev.mysql.com/doc/refman/8.0/en/query-log.html)와, 서버가 실행한 문장 수를 세는 상태 변수(`Com_select` · `Com_insert` · `Questions`, [MySQL 8.0 상태 변수 문서](https://dev.mysql.com/doc/refman/8.0/en/server-status-variables.html#statvar_Com_xxx))를 쓴다.

실무와의 거리: 네 장면 모두 MyBatis 코드 리뷰에서 바로 만난다. 가져갈 것은 넷이다. `${}`를 보면 무엇을 물을지([2절](#2-와---서버는-무엇을-받나)). 대량 insert의 방식과 드라이버 설정이 서버 문장 수를 어떻게 바꾸는지([3절](#3-1만-행-넣기--반복문--foreach--batch)). N+1을 select 수로 확인하는 법([4절](#4-n1--주문-100개를-상품과-함께)). 트랜잭션 안에서 옛 값이 보일 때 원인을 가르는 법([5절](#5-1차-캐시--다른-커넥션이-바꾸면)).

예제 표는 절마다 바뀐다. 2절과 5절은 회원 표 `member`(id · name · age, 5행), 3절은 빈 표 `bulk_item`에 1만 행을 넣고, 4절은 주문 `orders` 100행과 주문상품 `order_item` 300행이다. 바뀌는 곳마다 표 모양과 처음 값을 그 자리에서 밝힌다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/mb`](../../../src/mb/java/com/example/demo/notes/mb/README.md). 용어가 막히면 [용어집 데이터베이스](../basics/glossary.md#데이터베이스)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [기초 05 8-1절 JDBC](../basics/05-database.md#8-1-jdbc--맨-아래-표준) **(가장 중요)** — `PreparedStatement`와 `?` 자리표시자, SQL 인젝션. 이 노트의 2절 `#{}`와 `${}`가 이 그림을 서버 쪽에서 다시 본다
> - [JPA 노트 5-2절 N+1](../jpa/concept.md#5-2-n1--목록-1번--하나씩-n번) · [8-4절 rewriteBatchedStatements](../jpa/concept.md#8-4-rewritebatchedstatements--드라이버가-문장을-합친다) — 같은 문제를 JPA로 쟀다. 이 노트의 3절 1만 행 넣기 · 4절 N+1에서 비교한다
> - [캐시 노트 3-3절 MyBatis 1차 캐시](../cache/concept.md#3-3-덤--mybatis-1차-캐시) — 1차 캐시(로컬 캐시, SqlSession local cache)를 처음 쟀다. 이 노트의 5절 1차 캐시는 그 절이 재지 않은 경우(다른 커넥션의 변경, 같은 세션의 update)를 잰다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8 · Docker(OrbStack) · MySQL 8.0.46(이미지 `mysql:8.0`, 데이터는 컨테이너 메모리) · Spring Boot 3.5.15 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · MySQL Connector/J 9.7.0 · JDK 21. 2026-12-24에 쟀다. 시간을 재는 실험 중 insert · nplus1은 **예열 1회 뒤 3회**, SLEEP(2-2)은 예열 없이 3회, limit은 1회다(표마다 적는다). 앱과 MySQL이 같은 맥 안에 있어 왕복이 짧다. 실제 서버에서는 왕복마다 네트워크 시간이 더해진다. 드라이버 설정은 모두 기본값에서 시작한다. 내 앱의 접속 문자열(JDBC URL)에 `rewriteBatchedStatements` · `useServerPrepStmts` · `useLocalSessionState` 같은 설정이 이미 있으면 2절(서버가 받는 SQL) · 3절(1만 행 넣기) 결과가 달라지니, 그것부터 본다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [`#{}`와 `${}` — 서버는 무엇을 받나](#2-와---서버는-무엇을-받나)
3. [1만 행 넣기 — 반복문 · foreach · BATCH](#3-1만-행-넣기--반복문--foreach--batch)
4. [N+1 — 주문 100개를 상품과 함께](#4-n1--주문-100개를-상품과-함께)
5. [1차 캐시 — 다른 커넥션이 바꾸면](#5-1차-캐시--다른-커넥션이-바꾸면)
6. [할 수 있다 · PR에서 물어볼 것](#6-할-수-있다--pr에서-물어볼-것)
7. [핵심 정리 · 지금은 건너뛰어도 되는 것](#7-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 숫자 하나, 단어 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [7절 핵심 정리](#7-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다. 질문 끝 괄호는 답이 나오는 절이다. 2절은 `#{}`와 `${}`, 3절은 1만 행 넣기, 4절은 N+1, 5절은 1차 캐시다.

1. `WHERE name = #{name}`에 `' OR '1'='1`을 넣으면 몇 행이 올까? `'${name}'`이면? (2절)
2. `#{}`를 쓰면 MySQL 서버는 `?`가 든 SQL을 받을까, 값이 들어간 SQL을 받을까? (2절)
3. `ORDER BY #{column}`에 `age`를 넣으면 나이순으로 정렬될까? (2절)
4. 1만 행을 한 줄씩 insert(한 트랜잭션)하면 서버가 받는 문장은 몇 개쯤일까? (가) 약 1만 (나) 약 2만 (다) 1 (3절)
5. `ExecutorType.BATCH`로 바꾸면 서버가 실행하는 INSERT 문은 몇 개일까? (가) 1 (나) 200 (다) 1만 (3절)
6. 열 4개짜리 2만 행(자리표시자 8만 개)을 `<foreach>` 한 문장에 넣으면 65,535개 한도에 걸릴까? (3절)
7. 주문 100개를 `<collection select=...>`로 읽으면 select는 몇 번? 조인 + `resultMap`이면? (4절)
8. `fetchType="lazy"`인데 주문 객체를 로그에 찍기만(`toString`) 하면 select가 더 나갈까? (4절)
9. 조인 쿼리에 `LIMIT 10`을 붙이면 주문 몇 개가 올까? (4절)
10. 트랜잭션 안에서 같은 select 두 번 사이에 다른 커넥션이 행을 바꾸면, 두 번째 select는 새 값을 볼까? 트랜잭션 밖이면? (5절)

---

## 2. `#{}`와 `${}` — 서버는 무엇을 받나

MyBatis 매퍼에서 값을 넣는 방법은 둘이다.

- **`#{}`**(자리표시자, PreparedStatement 파라미터): MyBatis가 SQL의 그 자리를 `?`로 바꾸고, 값은 JDBC `setString` 같은 메서드로 따로 넘긴다.
- **`${}`**(문자열 치환): MyBatis가 값을 SQL 문자열에 **그대로 이어 붙인다.** 따옴표도 이스케이프도 없다([MyBatis 문서 String Substitution](https://mybatis.org/mybatis-3/sqlmap-xml.html#String_Substitution)).

같은 검색을 두 방식으로 쓴 매퍼다. 회원 표 `member`(id · name · age)에서 이름으로 찾는다(`MemberMapper.xml`, 줄였다).

```xml
<!-- MemberMapper.xml · findByNameSafe · findByNameUnsafe (resultType 줄임) -->
<select id="findByNameSafe" resultType="Member">
  SELECT id, name, age FROM member WHERE name = #{name}
</select>

<select id="findByNameUnsafe" resultType="Member">
  SELECT id, name, age FROM member WHERE name = '${name}'
</select>
```

`member`에는 5행이 있다. kim(31) · lee(25) · park(42) · choi(28) · jung(35). 매퍼를 부르는 동안만 MySQL **general log**(서버가 받은 문장을 전부 남기는 로그)를 켜서 서버가 실제로 받은 SQL을 찍는다.

> **예측.** 입력 `kim`과 `' OR '1'='1`을 두 매퍼에 넣는다. 각각 몇 행일까? 그리고 `#{}` 매퍼에서 서버가 받은 SQL은 (가) `... WHERE name = ?` (나) `... WHERE name = '값'` 중 어느 쪽일까?
>
> 아래 명령은 2-1 LIKE · 2-2 ORDER BY 자리 · 2-3 허용 목록 · 2-4 IN 목록의 결과까지 한 번에 찍는다. 돌리기 전에 셋을 더 적는다.
> - 정렬 기준을 화면에서 고르게 하려고 `ORDER BY #{column}`을 썼다. `age`를 넣으면 (가) 나이순 (나) 오류 (다) 정렬이 안 된 순서 중 무엇일까? `ORDER BY ${column}`에 `SLEEP(0.2)`를 넣으면 무슨 일이 생길까?([2-2 ORDER BY 자리](#2-2-order-by-자리--열-이름을-받을-때))
> - `WHERE id IN (#{ids})`에 문자열 `"1,2,3"`을 넣으면 몇 행일까? (가) 3 (나) 0 (다) 1 (라) 오류([2-4 IN 목록](#2-4-in-목록--쉼표-문자열-하나를-넘기면))
>
> 다 적은 뒤 돌린다.

**실험 준비** — 표는 `member` 하나이고, 실행할 때마다 지우고 위 5행으로 다시 만든다. 작은 Spring Boot 앱(웹 서버 없음)을 띄워 매퍼를 차례로 부른다. 출력은 `## (1)` ~ `## (8)` 여덟 묶음이고, 번호는 프로그램이 붙인 것이다. (1)은 이름 검색, (2)는 2-1 LIKE, (3) · (4)는 2-2 ORDER BY 자리, (5)는 2-3 허용 목록, (6)은 2-4 IN 목록, (7)은 드라이버 설정 `useServerPrepStmts=true`, (8)은 MyBatis 로그다. 이 절의 답에서는 (1) · (7) · (8)을 본다.

**출력 읽는 법** — `#{} → 1행 [kim(31)]`은 그 매퍼가 돌려준 행 수와 행(`이름(나이)`)이다. 바로 아래 `서버:` 줄은 그 매퍼를 부르는 동안만 general log를 켜서 읽은, 서버가 받은 문장이다. `FROM member`가 든 문장만 골랐다. `|` 앞은 general log가 적은 명령 종류다. `Query`는 완성된 SQL 한 문장이고, `Prepare` · `Execute`는 서버 쪽 준비문의 준비와 실행이다. 긴 문장은 들여 쓴 다음 줄로 이어진다.

Docker(이 맥은 OrbStack)를 켜 둔다. 첫 실행은 MySQL 컨테이너를 띄우느라 더 걸린다. `-q`라 첫 줄이 나올 때까지 화면이 조용하다. 명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다.

```bash
# MbLab.java → sc/SqlLab.java · run()
./gradlew -q mbLab -Pscenario=sql
```

<details>
<summary>답 펼치기</summary>

출력의 (1)이다. 결과는 시간 줄을 빼고 실행마다 같았다([runbook ① 검색 두 방식](runbook.md#-검색-두-방식--sql)).

```text
입력: kim
   #{} → 1행 [kim(31)]
      서버: Query | SELECT id, name, age FROM member WHERE name = 'kim'
   ${} → 1행 [kim(31)]
      서버: Query | SELECT id, name, age FROM member WHERE name = 'kim'
입력: ' OR '1'='1
   #{} → 0행 []
      서버: Query | SELECT id, name, age FROM member WHERE name = ''' OR
            ''1''=''1'
   ${} → 5행 [kim(31), lee(25), park(42), choi(28), jung(35)]
      서버: Query | SELECT id, name, age FROM member WHERE name = '' OR
            '1'='1'
```

- 평범한 입력 `kim`에서는 두 매퍼가 **똑같은 SQL**을 보냈다. 테스트를 평범한 값으로만 하면 `${}`의 문제가 안 보인다.
- `${}`는 입력이 SQL의 일부가 되어 `name = '' OR '1'='1'`이 됐다. 조건이 항상 참이라 **전체 5행**이 왔다. 이것이 SQL 인젝션이다.
- `#{}`는 입력 전체가 문자열 값 하나로 남았다. 작은따옴표가 `''`로 바뀌어(이스케이프) 이름이 `' OR '1'='1`인 회원을 찾았고, 그런 회원은 없어서 0행이다.

**서버는 `?`를 받지 않았다.** 받은 것은 값이 이미 들어간 완성된 SQL이다(`Query`). MySQL 드라이버(Connector/J)는 기본 설정에서 `?`에 값을 **드라이버 안에서** 이스케이프해 끼워 넣고 문장 하나로 보낸다. 이것을 클라이언트 쪽 준비문(client-side prepared statement)이라 한다([Connector/J 문서 `useServerPrepStmts`](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-prepared-statements.html), 기본값 false). 준비문은 `PreparedStatement`를 말한다. 안전한 이유는 "서버가 값을 따로 받아서"가 아니라 "드라이버가 값을 문자열 리터럴 하나로 감싸서"다. 서버의 준비문 카운터(`Com_stmt_prepare`)도 이 검색에서 0이었다(다시 돌려 확인, [review.md](review.md)).

[기초 05 8-1절 JDBC](../basics/05-database.md#8-1-jdbc--맨-아래-표준)의 "값을 '값으로만' 보낸다"는 값이 **SQL 문법으로 해석되지 않는다**는 뜻이다. 서버가 `?`를 받는다는 뜻은 아니다. MyBatis 로그의 `Preparing: … ?`도 같은 오해를 부른다. 출력의 (8)은 매퍼 로그를 켜고 같은 검색을 했다.

```text
[log] ==>  Preparing: SELECT id, name, age FROM member WHERE name = ?
[log] ==> Parameters: ' OR '1'='1(String)
[log] <==      Total: 0
   #{} → 0행 []
      서버: Query | SELECT id, name, age FROM member WHERE name = ''' OR
            ''1''=''1'
```

MyBatis 로그는 `?`가 든 SQL과 값을 따로 찍었다. 드라이버에 넘기기 **전**의 모양이다. 서버가 받은 것은 아래 `Query` 한 줄이다.

드라이버 설정 `useServerPrepStmts=true`로 바꾸면 그때 서버가 `?`를 받는다. 출력의 (7)이다.

```text
   #{} → 0행 []
      서버: Prepare | SELECT id, name, age FROM member WHERE name = ?
      서버: Execute | SELECT id, name, age FROM member WHERE name = '\' OR
            \'1\'=\'1'
```

`Prepare`에 `?`가 있고, `Execute`에서 값이 따로 갔다(general log는 읽기 좋게 값을 채워 보여 준다). 어느 쪽이든 `#{}`는 안전했다.

</details>

### 2-1. LIKE도 `#{}`로 쓸 수 있다

`${}`가 가장 자주 끼어드는 곳은 LIKE 검색이다. `'%${q}%'`처럼 쓰기 쉽기 때문이다. `%`를 붙이는 일은 SQL 쪽 `CONCAT`에 맡기면 `#{}`로 쓸 수 있다.

```xml
<!-- MemberMapper.xml · searchLike 일부 -->
WHERE name LIKE CONCAT('%', #{q}, '%')
```

`-Pscenario=sql` 출력의 (2)다([runbook ① 검색 두 방식](runbook.md#-검색-두-방식--sql)).

```text
## (2) LIKE 도 #{} 로 — CONCAT('%', #{q}, '%')
입력: i
   #{} → 2행 [kim(31), choi(28)]
      서버: Query | SELECT id, name, age FROM member WHERE name LIKE
            CONCAT('%', 'i', '%') ORDER BY id
입력: ' OR '1'='1
   #{} → 0행 []
      서버: Query | SELECT id, name, age FROM member WHERE name LIKE
            CONCAT('%', ''' OR ''1''=''1', '%') ORDER BY id
```

입력 `i`는 kim · choi 2행, `' OR '1'='1`은 0행이었다. 서버가 받은 SQL은 `LIKE CONCAT('%', ''' OR ''1''=''1', '%')`다. 입력은 값 자리를 벗어나지 못했다.

따옴표 안에 `#{}`를 넣으면(`'%#{q}%'`) `?`가 문자열 안에 묻혀 자리표시자로 보이지 않는다. 그래서 `Parameter index out of range`가 난다(다시 돌려 확인). 이 오류를 피하려고 `${}`로 바꾸지 말고 `CONCAT`을 쓴다.

### 2-2. ORDER BY 자리 — 열 이름을 받을 때

정렬 기준을 화면에서 고르게 하려고 `ORDER BY #{column}`을 쓴다.

> **맞춰 보기.** 2절 예측에서 적은 답을 출력의 (3) · (4)와 맞춰 본다.

<details>
<summary>답 펼치기</summary>

출력의 (3) · (4)다.

```text
## (3) ORDER BY 자리 — 입력 "age"
   #{} → 5행 [kim(31), lee(25), park(42), choi(28), jung(35)]
      서버: Query | SELECT id, name, age FROM member ORDER BY 'age'
   ${} → 5행 [lee(25), choi(28), kim(31), jung(35), park(42)]
      서버: Query | SELECT id, name, age FROM member ORDER BY age

## (4) 정렬 칸에 SQL 을 넣으면 — 입력 "SLEEP(0.2)", 3회
   1회: 5행, 1021 ms
   2회: 5행, 1011 ms
   3회: 5행, 1011 ms
```

- `#{}`는 **오류 없이** 정렬만 안 됐다. 서버가 받은 것은 `ORDER BY 'age'`다. 열 이름이 아니라 **문자열 상수** `'age'`로 정렬했다. 모든 행의 정렬 값이 같으니 순서가 그대로다. 예외가 없어서 테스트 데이터가 우연히 정렬돼 있으면 놓친다.
- `#{}`는 **값** 자리에만 쓸 수 있다. 열 이름 · 정렬 방향 · 테이블 이름은 값이 아니라 **SQL 조각**이다. 그래서 이 자리는 `${}`밖에 없다([MyBatis 문서 String Substitution](https://mybatis.org/mybatis-3/sqlmap-xml.html#String_Substitution)).
- `${}`에 `SLEEP(0.2)`를 넣으니 행마다 0.2초씩, 5행이라 세 번 모두 **1.01 ~ 1.02초**가 걸렸다. 정렬 칸에 넣은 함수가 서버에서 실행됐다는 뜻이다. `;`로 문장을 하나 더 붙이지 못해도 이 자리로 서버에서 식을 돌릴 수 있다. 정렬 순서가 바뀌는지를 보고 다른 테이블의 값을 알아내는 데도 이 자리가 쓰인다(재지 않았다).

</details>

### 2-3. 허용 목록 — `${}`를 써야 할 때

`${}`가 필요한 자리는 **사용자 입력을 SQL 조각으로 바로 쓰지 않는다.** 입력은 키로만 받고, SQL 조각은 코드에 박아 둔 목록(허용 목록, 화이트리스트)에서 고른다. 목록에 없으면 거절한다(`MemberSort.java`, 줄였다).

```java
// MemberSort.java 일부 + 부르는 곳 sc/SqlLab.java · run() 일부
public enum MemberSort {
    NAME("name"), AGE("age"), NEWEST("id DESC");
    // from(input): 이름이 같은 것을 찾고, 없으면 IllegalArgumentException
}

mapper.sortedUnsafe(MemberSort.from(input).sql());   // ORDER BY ${column}
```

`-Pscenario=sql` 출력의 (5)다([runbook ① 검색 두 방식](runbook.md#-검색-두-방식--sql)). 입력마다 고른 SQL 조각과, 그 아래 줄에 정렬된 결과를 찍는다.

```text
## (5) 허용 목록(MemberSort) 을 거쳐 ${} 로
   입력 age          → ORDER BY age
      [lee(25), choi(28), kim(31), jung(35), park(42)]
   입력 newest       → ORDER BY id DESC
      [jung(35), choi(28), park(42), lee(25), kim(31)]
   입력 SLEEP(0.2)   → 거절: 정렬 기준이 아니다: SLEEP(0.2)
```

출력의 (5)에서 `age` · `newest`는 각각 `ORDER BY age` · `ORDER BY id DESC`로 정렬됐고, `SLEEP(0.2)`는 매퍼에 닿기 전에 `거절: 정렬 기준이 아니다`였다. `${}`에 들어가는 문자열은 이제 enum 셋 중 하나뿐이다. 정렬 방향(`ASC` · `DESC`)도 같은 방식으로 따로 받는다. 리뷰에서 볼 것은 `${}` 하나하나가 **어디서 온 문자열인가**다.

### 2-4. IN 목록 — 쉼표 문자열 하나를 넘기면

`${}`가 끼어드는 또 하나의 흔한 자리가 `IN`이다. `IN (#{ids})`에 `"1,2,3"`을 넘겨 보고 안 되니 `${}`로 바꾸는 흐름이다. 매퍼 둘을 비교한다(`MemberMapper.xml`, 줄였다).

```xml
<!-- MemberMapper.xml · findByIdsCsv · findByIds (resultType 줄임) -->
<select id="findByIdsCsv" resultType="Member">
  SELECT id, name, age FROM member WHERE id IN (#{csv}) ORDER BY id
</select>

<select id="findByIds" resultType="Member">
  SELECT id, name, age FROM member WHERE id IN
  <foreach collection="ids" item="i" open="(" separator="," close=")">
    #{i}
  </foreach>
  ORDER BY id
</select>
```

> **맞춰 보기.** 2절 예측에서 적은 `IN (#{ids})`의 답을 출력의 (6)과 맞춰 본다. 빈 목록이면 어떻게 될지도 먼저 적어 본다.

<details>
<summary>답 펼치기</summary>

출력의 (6)이다.

```text
IN (#{csv}), csv = "1,2,3"
   #{} → 1행 [kim(31)]
      서버: Query | SELECT id, name, age FROM member WHERE id IN ('1,2,3')
            ORDER BY id
<foreach>, ids = [1, 2, 3]
   #{} → 3행 [kim(31), lee(25), park(42)]
      서버: Query | SELECT id, name, age FROM member WHERE id IN ( 1 , 2 , 3
            ) ORDER BY id
<foreach>, ids = [] (빈 목록)
   #{} → 예외 SQLSyntaxErrorException: You have an error in your SQL
      syntax; check the manual that corresponds to your MySQL server
      version for the right syntax to use near 'ORDER BY id' at line 3
```

- `IN (#{csv})`는 **오류 없이 1행**이다. 서버는 `IN ('1,2,3')`, 곧 문자열 값 하나를 받았다. MySQL은 숫자 열 `id`와 비교하려고 이 문자열을 숫자로 바꾸면서([MySQL 8.0 형 변환](https://dev.mysql.com/doc/refman/8.0/en/type-conversion.html)) 앞의 `1`만 읽었다. 같은 SQL을 MySQL 클라이언트에서 치고 `SHOW WARNINGS`를 보면 `1292 Truncated incorrect DOUBLE value: '1,2,3'`이 있다([runbook ① 검색 두 방식](runbook.md#-검색-두-방식--sql)). 2-2 ORDER BY 자리에서 본 `ORDER BY 'age'`와 같은 모양의 문제다. 오류 없이 **틀린 결과**를 준다.
- 목록은 `<foreach>`로 펼친다. 값마다 `?`가 하나씩 생긴다.
- **빈 목록이면 문법 오류다.** `IN` 뒤가 비어 `IN ORDER BY id`가 된다. 같은 이유로 빈 목록을 `<foreach>` INSERT([3절 1만 행 넣기](#3-1만-행-넣기--반복문--foreach--batch)의 (b) 방식)에 넘기면 `VALUES` 뒤가 빈다(다시 돌려 확인). 매퍼를 부르기 전에 서비스에서 빈 목록을 거른다.

</details>

---

## 3. 1만 행 넣기 — 반복문 · foreach · BATCH

여기서부터는 읽기가 아니라 쓰기를 잰다. 그래서 회원 표 대신 빈 표 `bulk_item`에 넣는다. 열 넷은 `order_no` · `name` · `price` · `qty`이고, id는 DB가 정한다. 자바 쪽의 `Item`은 이 표의 한 행을 담는 객체, `ItemMapper`는 이 표에 넣는 매퍼다.

`bulk_item`(열 4개 + `AUTO_INCREMENT` id)에 1만 행을 넣는다. 모두 트랜잭션 하나다(`InsertService.java`, 줄였다).

```java
// InsertService.java · loop() · foreach() · 생성자 · batch() 일부
@Transactional
public void loop(List<Item> items) {          // (a) 한 줄씩
    for (Item it : items) mapper.insert(it);
}

@Transactional
public void foreach(List<Item> items, int chunk) {   // (b) VALUES 여러 행
    for (int i = 0; i < items.size(); i += chunk)
        mapper.insertAll(items.subList(i, Math.min(items.size(), i + chunk)));
}

// (c)가 쓰는 매퍼. BATCH 실행기로 만든 SqlSessionTemplate 에서 꺼낸다
batchMapper = new SqlSessionTemplate(factory, ExecutorType.BATCH)
        .getMapper(ItemMapper.class);

@Transactional
public void batch(List<Item> items) {         // (c) BATCH 실행기
    for (Item it : items) batchMapper.insert(it);
}
```

(d)는 코드가 아니라 접속 문자열(JDBC URL)에 설정 하나를 더한다.

```properties
# 설명용 예시 (레포에 없음) — 실제 코드는 sc/InsertLab.java · run()
spring.datasource.url=jdbc:mysql://…/db?rewriteBatchedStatements=true
```

`ExecutorType.BATCH` 매퍼를 SIMPLE 매퍼와 같은 트랜잭션 안에서 섞어 부르면 `Cannot change the ExecutorType when there is an existing transaction` 예외가 난다([mybatis-spring 3.0.5 `SqlSessionUtils` 소스](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/main/java/org/mybatis/spring/SqlSessionUtils.java#L165)). 앱 전체를 BATCH로 바꾸는 설정 `mybatis.executor-type=batch`도 있다([mybatis-spring-boot 3.0.5 문서 원본](https://github.com/mybatis/spring-boot-starter/blob/mybatis-spring-boot-3.0.5/mybatis-spring-boot-autoconfigure/src/site/markdown/index.md)). 이것은 모든 매퍼의 반환값과 보내는 시점을 바꾼다([3-4 `useGeneratedKeys`](#3-4-usegeneratedkeys--채워진-id는-누가-정했나) 끝의 BATCH 이야기).

| 방식                | 하는 일                                                                                                                                                                        |
| ------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| (a) 반복문          | 매퍼 `insert`를 1만 번. MyBatis 기본 실행기(`SIMPLE`, [설정 `defaultExecutorType`](https://mybatis.org/mybatis-3/configuration.html#settings))는 부를 때마다 SQL을 바로 보낸다 |
| (b) foreach         | `<foreach>`로 `VALUES (...), (...), ...` 한 문장. (b')는 1,000행씩 10문장                                                                                                      |
| (c) BATCH           | `ExecutorType.BATCH`(BATCH 실행기)로 만든 `SqlSessionTemplate`의 매퍼. SQL을 모았다가 flush 때 한꺼번에 보낸다(flush 시점은 3-4). 트랜잭션 밖이면 호출마다 보낸다              |
| (d) BATCH + rewrite | (c)와 같은 코드. 접속 문자열에 `rewriteBatchedStatements=true`만 더한다                                                                                                        |

세 매퍼 모두 `useGeneratedKeys="true" keyProperty="id"`다. DB가 정한 id를 객체에 다시 채워 달라는 설정이다([MyBatis 문서 insert](https://mybatis.org/mybatis-3/sqlmap-xml.html#insert.2C_update_and_delete)).

> **예측.** 세 가지를 적는다. 첫째, (a)에서 서버가 받는 문장은 1만 개쯤일까, 2만 개쯤일까? 둘째, (c) BATCH에서 서버가 실행하는 INSERT 문은 몇 개일까? 셋째, 가장 빠른 방식과 (a)는 몇 배 차이일까(2배 · 10배 · 50배 넘게)?

**실험 준비** — 표는 `bulk_item` 하나다. 방식마다 예열 1회 뒤 3회 넣고, 회마다 표를 비우고(`TRUNCATE`) 새 `Item` 1만 개로 넣는다. 시간을 재므로 general log는 끈다. 순서는 기본 접속의 앱으로 (a) · (b) · (b') · (c), 접속 문자열에 `rewriteBatchedStatements=true`를 더한 앱으로 (d)와 "(a) 반복문 + rewrite", `useLocalSessionState=true`를 더한 앱으로 (e)다. (e)는 [3-1 반복문은 왕복이 두 배였다](#3-1-반복문은-왕복이-두-배였다)에서, "(a) 반복문 + rewrite"는 [3-2 BATCH만으로는 서버 문장 수가 그대로다](#3-2-batch만으로는-서버-문장-수가-그대로다)에서 본다. 어느 방식이든 회마다 1만 행이 들어간다. 출력의 열 뜻은 표 바로 아래에 있다.

```bash
# MbLab.java → sc/InsertLab.java · run()
./gradlew -q mbLab -Pscenario=insert
```

<details>
<summary>답 펼치기</summary>

방식마다 예열 1회 뒤 3회. 회마다 테이블을 비우고(`TRUNCATE`) 새 객체 목록으로 넣었다([runbook ② 1만 행 넣기](runbook.md#-1만-행-넣기--insert)). 아래는 (a) ~ (d)만 옮겼다.

```text
방식                   회      ms  INSERT   문장  키(첫/끝, 빈 것)
(a) 반복문 insert       1    7497   10000  20003  1/10000, 0, 연속
(a) 반복문 insert       2    7030   10000  20003  1/10000, 0, 연속
(a) 반복문 insert       3    6949   10000  20003  1/10000, 0, 연속
(b) foreach 한 문장     1     335       1      5  1/10000, 0, 연속
(b) foreach 한 문장     2     213       1      5  1/10000, 0, 연속
(b) foreach 한 문장     3     220       1      5  1/10000, 0, 연속
(b') foreach 1000씩     1     178      10     23  1/10000, 0, 연속
(b') foreach 1000씩     2     230      10     23  1/10000, 0, 연속
(b') foreach 1000씩     3     216      10     23  1/10000, 0, 연속
(c) BATCH               1    3467   10000  10004  1/10000, 0, 연속
(c) BATCH               2    3458   10000  10004  1/10000, 0, 연속
(c) BATCH               3    3398   10000  10004  1/10000, 0, 연속
(d) BATCH+rewrite       1     121       1      5  1/10000, 0, 연속
(d) BATCH+rewrite       2     108       1      5  1/10000, 0, 연속
(d) BATCH+rewrite       3      88       1      5  1/10000, 0, 연속
```

- INSERT = 서버가 실행한 INSERT 문 수(`Com_insert` 증가분). 문장 = 서버가 받은 문장 전부(`Questions` 증가분, `SET` · `COMMIT` 포함).
- 키 = 넣은 뒤 객체의 id. 첫 행/끝 행, 비어 있는(`null`) 수, "연속"은 모든 행이 첫 id + 순번이라는 뜻이다.

| 방식                | 걸린 시간 (3회)   | 서버 INSERT 문 | 서버가 받은 문장 |
| ------------------- | ----------------- | -------------- | ---------------- |
| (a) 반복문          | 6.9 ~ 7.5초       | 10,000         | **20,003**       |
| (b) foreach 한 문장 | 0.21 ~ 0.34초     | 1              | 5                |
| (b') 1,000행씩      | 0.18 ~ 0.23초     | 10             | 23               |
| (c) BATCH           | 3.4 ~ 3.5초       | **10,000**     | 10,004           |
| (d) BATCH + rewrite | **0.09 ~ 0.12초** | **1**          | 5                |

(a)와 (d)는 같은 1만 행인데 **57 ~ 85배** 차이다(6,949 ÷ 121 ~ 7,497 ÷ 88ms). 차이를 만든 것은 MyBatis 코드가 아니라 **서버까지 간 왕복 수**다. 왕복은 앱이 문장 하나를 보내고 답을 받기까지 한 번이다. 네 방식 모두 키는 1만 개가 다 채워졌다(이 키는 드라이버가 행 수로 계산한 값이다. [3-4 `useGeneratedKeys`](#3-4-usegeneratedkeys--채워진-id는-누가-정했나)에서 본다).

</details>

### 3-1. 반복문은 왕복이 두 배였다

(a)의 문장 수는 2만 3개다. INSERT 1만 개 말고 1만 개가 더 있다. 3행만 넣으면서 general log를 켜 보았다([runbook ④ 서버가 받은 문장](runbook.md#-서버가-받은-문장--trace)).

**실험 준비** — 같은 `insert` 실험을 행 3개, 1회로 줄이고 general log를 실험 내내 켜 둔다(`-Pargs='--mb.rows=3 --mb.reps=1 --mb.only=a,c,d,e --mb.trace=true'`). 출력 끝에 서버가 받은 문장이 시간순으로 찍힌다. 줄 앞 숫자는 커넥션(스레드) 번호, `|` 앞은 명령 종류다. 78자를 넘는 줄은 잘라 `...`로 끝낸다. 실험 커넥션의 줄만 방식별로 추렸고, 예열 회차는 뺐다. 아래는 (a) 반복문이다.

```text
1026 Query | SET autocommit=0
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | COMMIT
1026 Query | SET autocommit=1
```

INSERT마다 앞에 `SELECT @@session.transaction_read_only`가 하나씩 있다. 드라이버가 "이 세션이 읽기 전용인가"를 서버에 묻는 문장이다([Connector/J 9.7.0 `ConnectionImpl.isReadOnly`](https://github.com/mysql/mysql-connector-j/blob/9.7.0/src/main/user-impl/java/com/mysql/cj/jdbc/ConnectionImpl.java#L1397) 소스). 그래서 왕복이 행마다 **두 번**이다.

[쓰기 경로 노트 6-3절 배치마다 끼는 select 하나](../write-path/concept.md#6-3-배치마다-끼는-select-하나)는 이 질문이 `executeBatch()` 앞에만 붙고 한 문장짜리 `executeUpdate()`에는 붙지 않았다고 적었다. MyBatis의 SIMPLE 실행기는 `executeUpdate()`가 아니라 `PreparedStatement.execute()`를 부른다([`PreparedStatementHandler.update`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/statement/PreparedStatementHandler.java#L48)를 `javap`로 확인했다). 그 `execute()`에는 매번 붙었다.

갈리는 이유는 드라이버 소스([Connector/J 9.7.0 `ClientPreparedStatement`](https://github.com/mysql/mysql-connector-j/blob/9.7.0/src/main/user-impl/java/com/mysql/cj/jdbc/ClientPreparedStatement.java#L301))에 있다. 세 메서드가 읽기 전용을 확인하는 방법이 다르다.

| 메서드            | 읽기 전용 확인                                                                  |
| ----------------- | ------------------------------------------------------------------------------- |
| `execute()`       | INSERT · UPDATE처럼 쓰는 문장이면 서버에 묻는다(`isReadOnly()`). 문장마다 한 번 |
| `executeUpdate()` | 드라이버가 기억한 값만 본다(`isReadOnly(false)`). 서버에 묻지 않는다            |
| `executeBatch()`  | 서버에 묻는다. 배치 하나에 한 번                                                |

SELECT는 읽기만 하는 문장이라 `execute()`로 보내도 묻지 않는다. 그래서 4절 N+1에서 셀 select 수에는 이 확인이 끼지 않는다.

드라이버 설정 `useLocalSessionState=true`([Connector/J 문서](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-performance-extensions.html))면 드라이버가 기억한 값을 쓰고 묻지 않는다. 같은 반복문을 이 설정으로 돌렸다(예열 1회 뒤 3회).

```text
(e) 반복문+localState   1    3669   10000  10003  1/10000, 0, 연속
(e) 반복문+localState   2    3761   10000  10003  1/10000, 0, 연속
(e) 반복문+localState   3    5152   10000  10003  1/10000, 0, 연속
```

문장이 2만 3개에서 1만 3개로 줄고, 시간은 6.9 ~ 7.5초에서 3.7 ~ 5.2초가 됐다(5.2초는 혼자 튄 회다. 다른 두 실행에서는 3.6 ~ 3.8초, [runbook ② 1만 행 넣기](runbook.md#-1만-행-넣기--insert)). 이 설정을 켜기 전에 볼 것은 쓰기 경로 노트 6-3절 배치마다 끼는 select 하나에 있다(SQL로 세션 설정을 바꾸는 코드가 있으면 드라이버의 기억이 틀린다). 반복문의 근본 해결은 이 설정이 아니라 왕복 수 자체를 줄이는 (b) · (d)다.

### 3-2. BATCH만으로는 서버 문장 수가 그대로다

(c) BATCH는 3.4 ~ 3.5초로, (a)의 절반쯤이다. 그런데 서버가 실행한 INSERT는 **여전히 1만 개**다. 줄어든 것은 3-1의 읽기 전용 확인(1만 → 1)뿐이다. 3행 BATCH의 general log도 `SELECT @@session.transaction_read_only` 한 번 뒤에 INSERT 세 줄이었다([runbook ④ 서버가 받은 문장](runbook.md#-서버가-받은-문장--trace)). 3-1과 같은 3행 실행에서 (c) 커넥션의 줄이다.

```text
== (c) BATCH
1026 Query | SET autocommit=0
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | COMMIT
1026 Query | SET autocommit=1
```

MyBatis는 `addBatch()`로 모아서 `executeBatch()` 한 번을 불렀다. 하지만 Connector/J는 기본 설정에서 배치를 받아도 **안에서 한 문장씩** 서버에 보낸다. [JPA 노트 8-4절 rewriteBatchedStatements](../jpa/concept.md#8-4-rewritebatchedstatements--드라이버가-문장을-합친다)가 JPA에서 본 것과 같다.

`rewriteBatchedStatements=true`를 켜면 드라이버가 모인 INSERT를 `VALUES (...), (...), ...` 여러 행 한 문장으로 **다시 쓴다**([Connector/J 문서 `rewriteBatchedStatements`](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-performance-extensions.html)). (d)의 INSERT 1, 시간 0.09 ~ 0.12초가 그것이다. 이 실험에서는 1만 행이 문장 **하나**로 합쳐졌다. 한 문장의 크기는 서버의 `max_allowed_packet`([MySQL 8.0 기본 64MB](https://dev.mysql.com/doc/refman/8.0/en/packet-too-large.html)) 안에서 드라이버가 정한다([3-3 foreach 한 문장의 한도](#3-3-foreach-한-문장의-한도)). 이 설정은 접속 문자열에 걸리므로 같은 접속을 쓰는 **모든** 배치에 적용된다. 켜기 전에 볼 것(upsert BATCH의 키, 한 행이 실패할 때의 결과)은 [3-4 `useGeneratedKeys`](#3-4-usegeneratedkeys--채워진-id는-누가-정했나) 끝에 있다.

같은 설정이 반복문 (a)에는 아무 효과가 없었다(6.8 ~ 8.5초, 문장 20,003, runbook ②의 "(a) 반복문+rewrite" 줄). 다시 쓸 배치가 없기 때문이다. **BATCH 실행기와 rewrite는 둘이 함께일 때** 효과가 난다.

### 3-3. foreach 한 문장의 한도

(b)는 1만 행 × 열 4개라 자리표시자가 4만 개다. MySQL의 준비문에는 자리표시자 **65,535개** 한도가 있고([MySQL 8.0.46 `sql_prepare.cc`](https://github.com/mysql/mysql-server/blob/mysql-8.0.46/sql/sql_prepare.cc#L1493)), 한 문장은 `max_allowed_packet`보다 클 수 없다.

> **예측.** 2만 행(자리표시자 8만 개)을 foreach 한 문장으로 넣으면 실패할까? `useServerPrepStmts=true`(서버 쪽 준비문)라면? `max_allowed_packet`을 256KB로 줄이면 1만 행은 어떻게 될까?

**실험 준비** — 표는 3절과 같은 `bulk_item`이다. 드라이버 설정마다 앱을 새로 띄우고, 경우마다 1회 넣어 성공 · 실패만 본다. 순서는 드라이버 기본(1만 · 2만 행 한 문장), `useServerPrepStmts=true`(1만 · 2만 행 한 문장, 2만 행 1,000행씩), 여기에 `emulateUnsupportedPstmts=false`를 더한 것(1만 · 2만 행 한 문장), 마지막으로 서버의 `max_allowed_packet`을 256KB로 줄이고 1만 행을 한 문장 · 1,000행씩 · BATCH + rewrite로 넣는다. 끝나면 `max_allowed_packet`을 64MB로 되돌린다.

```bash
# MbLab.java → sc/LimitLab.java · run()
./gradlew -q mbLab -Pscenario=limit
```

<details>
<summary>답 펼치기</summary>

경우마다 1회, 성공 · 실패만 본다([runbook ③ foreach 한 문장의 한도](runbook.md#-foreach-한-문장의-한도--limit)).

| 설정                                  | 행     | 자리표시자 | 결과                          |
| ------------------------------------- | ------ | ---------- | ----------------------------- |
| 드라이버 기본                         | 10,000 | 40,000     | 성공                          |
| 드라이버 기본                         | 20,000 | 80,000     | **성공**                      |
| `useServerPrepStmts=true`             | 20,000 | 80,000     | **성공**                      |
| 위 + `emulateUnsupportedPstmts=false` | 20,000 | 80,000     | 실패: `too many placeholders` |
| `max_allowed_packet` 256KB            | 10,000 | 40,000     | 실패: `PacketTooBigException` |
| 256KB, 1,000행씩                      | 10,000 | 4,000씩    | 성공 (INSERT 10)              |
| 256KB, BATCH + rewrite                | 10,000 | -          | 성공 (INSERT **2**)           |

- **기본 설정에서는 65,535개 한도에 안 걸렸다.** 2절에서 본 대로 드라이버가 값을 끼워 넣은 SQL 문자열 하나를 보내기 때문이다. 서버 입장에서 자리표시자가 없다.
- **서버 쪽 준비문인데도 성공했다.** general log를 보니 1만 행은 `Prepare` · `Execute`로 갔지만, 2만 행은 `Prepare` 없이 `Query` 하나로 갔다(이 답 끝의 general log). 서버가 준비를 거절하자 드라이버가 **알리지 않고 클라이언트 쪽으로 바꿨다.** 이것을 막는 `emulateUnsupportedPstmts=false`([Connector/J 문서](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-prepared-statements.html))를 주자 그제야 `Prepared statement contains too many placeholders`로 실패했다. 서버는 준비 요청을 받고 거절했다. 서버의 `Com_stmt_prepare`는 1 올랐고, 실패의 오류 번호는 서버 오류 1390이었다(노트를 만들며 따로 돌린 실험).
- **패킷 한도는 기본 설정에서도 걸린다.** 256KB로 줄이자 1만 행 한 문장(428,949바이트)은 드라이버가 보내기 전에 `Packet for query is too large`로 거절했다. 테이블에는 0행이 남았다. 1,000행씩 나누면 됐다.
- BATCH + rewrite는 패킷 한도에 맞춰 **드라이버가 알아서** 두 문장으로 나눴다. foreach는 크기를 직접 나눠야 하고, rewrite는 드라이버가 나눈다. 드라이버가 나누는 기준은 패킷 크기다. 자리표시자 수로는 나누지 않는다. 서버 쪽 준비문 + rewrite로 2만 행을 넣었을 때도 위 foreach처럼 몰래 클라이언트 쪽으로 바뀌어 성공했다(다시 돌려 확인).

두 번째 항목의 general log다. `--mb.trace=true`로 돌린 실행(`emulateUnsupportedPstmts=false` 경우를 더하기 전)에서 서버 쪽 준비문 커넥션(429번)의 줄만 옮겼다(접속 직후 두 줄은 runbook에서도 뺐다). 첫 묶음이 1만 행(`Prepare` · `Execute`), 둘째 묶음이 2만 행(`Query` 하나), 셋째 묶음이 1,000행씩이다.

```text
429 Query | SET autocommit=1
429 Query | SELECT @@session.transaction_read_only
429 Query | SELECT @@session.transaction_isolation
429 Query | SET autocommit=0
429 Prepare | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (?,...
429 Query | SELECT @@session.transaction_read_only
429 Execute | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (10...
429 Query | COMMIT
429 Query | SET autocommit=1
429 Query | SET autocommit=0
429 Query | SELECT @@session.transaction_read_only
429 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (1000...
429 Query | COMMIT
429 Query | SET autocommit=1
429 Query | SET autocommit=0
429 Prepare | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (?,...
429 Query | SELECT @@session.transaction_read_only
429 Execute | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (10...
429 Prepare | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (?,...
```

기본 64MB에서 1만 행 한 문장은 여유가 크다. 하지만 행이 크거나(긴 텍스트) 개수가 입력에 따라 달라지는 foreach는, 운영 DB의 `max_allowed_packet`을 모르면 **어느 날 갑자기** 실패한다. foreach는 1,000행 안팎으로 나눠 보내는 쪽이 안전하다. 이 실험에서는 나눈 쪽(b')이 한 문장(b)보다 느리지도 않았다.

</details>

### 3-4. `useGeneratedKeys` — 채워진 id는 누가 정했나

3절 표의 "키" 열이 모두 `1/10000, 0, 연속`이었다. 반복문 · foreach · BATCH · BATCH + rewrite 모두, 넣은 뒤 1만 개 객체의 id가 1 ~ 10000으로 순서대로 채워졌다.

이 id는 서버가 행마다 알려 준 값이 아니다. 드라이버가 첫 id([`LAST_INSERT_ID()`](https://dev.mysql.com/doc/refman/8.0/en/information-functions.html#function_last-insert-id))에서 시작해 **영향받은 행 수만큼** 더해 **계산**한다([Connector/J 9.7.0 `StatementImpl.getGeneratedKeysInternal`](https://github.com/mysql/mysql-connector-j/blob/9.7.0/src/main/user-impl/java/com/mysql/cj/jdbc/StatementImpl.java#L1572) 소스). 그래서 여러 행을 한 문장으로 보낸 (b) · (d)의 "연속"은 구조상 늘 참이다. 이 열은 "id가 채워졌다"까지만 보여 주고, "DB의 id와 같다"는 보여 주지 않는다. 평범한 INSERT는 8스레드가 동시에 8만 행을 넣어도 드라이버 키와 DB id가 모두 맞았다(다시 돌려 확인).

영향받은 행 수가 넣은 행 수와 다르면 계산이 틀린다. 아래는 이미 있는 `b`와 함께 `a, b, c` 3행을 넣은 결과다(다시 돌려 확인, 1회).

| 문장                                        | 드라이버 반환 · 키           | 결과                                                      |
| ------------------------------------------- | ---------------------------- | --------------------------------------------------------- |
| `INSERT IGNORE` 여러 행                     | 반환 2, 키 [2, 3]            | DB는 a=2 · c=3. MyBatis는 앞에서부터 채워 b가 3, c는 빈다 |
| `ON DUPLICATE KEY UPDATE` + BATCH + rewrite | 반환 [-2, -2, -2], 키 4개    | 3행에 키 4개라 MyBatis가 `Too many keys are generated`    |
| `ON DUPLICATE KEY UPDATE` + BATCH(기본)     | 반환 [1, 2, 1], 키 [2, 1, 4] | 맞다. 문장마다 서버가 id를 돌려준다                       |

두 번째 줄은 flush 때 예외로 터진다. 이미 돌고 있던 upsert BATCH가, 접속 문자열에 rewrite를 더한 날부터 실패할 수 있다는 뜻이다.

**BATCH의 id는 flush 때 채워진다.** BATCH 실행기는 SQL을 모았다가 flush 때 보낸다. flush는 커밋 직전, 같은 세션에서 select를 하기 직전, `flushStatements()`를 부를 때다([`BatchExecutor`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/BatchExecutor.java#L87)의 `doQuery`가 맨 앞에서 `flushStatements()`를 부른다). id는 `doFlushStatements`가 `executeBatch()` 뒤에 채운다([소스](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/BatchExecutor.java#L126)). 3행으로 보면 flush 전에는 `null` 셋, 뒤에는 1 · 2 · 3이었다(다시 돌려 확인). 트랜잭션 밖에서 BATCH 매퍼를 부르면 mybatis-spring이 호출마다 커밋한다([mybatis-spring 3.0.5 문서 원본](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/site/markdown/transactions.md)). 모으지 않는다. 그래도 반환값은 행 수가 아니라 `-2147482646`이다(다시 돌려 확인, [실패 신호 노트 7-1 BATCH 실행기](../failure-signals/concept.md#7-1-batch-실행기--숫자도-실패-위치도-달라진다)). "BATCH로 바꿨는데 안 빨라진다"면 `@Transactional`이 걸렸는지부터 본다.

**배치 중 한 행이 실패하면** 기본과 rewrite가 다르다. `a, b, a(중복), c`를 자동 커밋 BATCH로 넣었다(다시 돌려 확인).

| 설정    | 실패한 배치의 행별 결과 | DB에 남은 행 |
| ------- | ----------------------- | ------------ |
| 기본    | [1, 1, -3, 1]           | a · b · c    |
| rewrite | [-3, -3, -3, -3]        | 없음         |

기본은 실패한 행 **뒤의 행도** 실행한다. rewrite는 합친 문장 하나가 통째로 실패한다. 성공했을 때의 행별 결과도 rewrite면 1이 아니라 전부 -2([`SUCCESS_NO_INFO`](https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/Statement.html#SUCCESS_NO_INFO), "성공, 행 수 모름")다. `@Transactional` 안이면 어느 쪽이든 롤백이라 차이가 안 보인다. 차이가 나는 것은 트랜잭션 밖의 BATCH, 예외를 잡고 커밋하는 코드, `flushStatements()` 결과로 들어간 행 수를 세는 코드다.

---

## 4. N+1 — 주문 100개를 상품과 함께

N+1은 부모 한 줄에 자식이 여러 줄 딸린 표 두 개가 있어야 생긴다. 그래서 여기서는 회원 · `bulk_item` 대신 주문 표 둘로 바꾼다. `orders`(id · customer)는 id 1 ~ 100, 고객 `c1` ~ `c100`이다. `order_item`(id · order_id · product · qty)은 주문마다 상품 `p1` · `p2` · `p3` 세 줄이다. 자바 쪽에서는 주문 하나가 `Order`(id · customer · items), 상품 한 줄이 `OrderItem`이다.

주문(`orders`) 100행, 주문마다 상품(`order_item`) 3개씩 300행이다. 주문 목록을 상품과 함께 읽는 매퍼를 셋 만든다(`OrderMapper.xml`, 줄였다).

```xml
<!-- OrderMapper.xml · orderNested · orderLazy · orderJoin 일부 -->
<!-- (1) 중첩 select: 주문 한 줄마다 findItems 를 따로 부른다 -->
<collection property="items" column="id" select="findItems"
            fetchType="eager"/>

<!-- (lazy) 같은데 fetchType="lazy": items 에 손댈 때 부른다 -->
<collection property="items" column="id" select="findItems"
            fetchType="lazy"/>

<!-- (2) 조인 한 번, <id> 로 주문마다 묶는다 -->
<collection property="items" ofType="OrderItem">
  <id property="id" column="item_id"/>
  ...
</collection>
```

**N+1**은 목록 1번 + 줄마다 1번씩, 쿼리가 N + 1번 나가는 것이다([JPA 노트 5-2절 N+1](../jpa/concept.md#5-2-n1--목록-1번--하나씩-n번)). select 수는 서버의 `Com_select` 증가분으로 센다.

> **예측.** 아래 경우마다 select 수를 적는다. 1 · 4 · 101 중 하나다.
> (1) 중첩 select (2) 조인 + `resultMap` (3) lazy로 읽고 주문 id · 고객만 쓴다 (4) lazy로 읽고 상품까지 센다 (5) lazy로 읽고 **앞 주문 3개**의 상품만 센다 (6) lazy로 읽고 주문마다 `toString()`만 부른다(로그에 찍듯이, `toString`은 상품을 안 쓴다) (7) lazy로 읽어 돌려준 뒤 **트랜잭션 밖에서** 상품을 센다. (7)은 예외가 날까?
> 하나 더. (8) 조인 + `resultMap` 쿼리에 `LIMIT 10`을 붙이면 주문 몇 개가 올까?

**실험 준비** — 실행할 때마다 두 표를 지우고 위 100행 · 300행으로 다시 만든다. 경우마다 예열 1회 뒤 3회 돌린다. select 수는 그동안의 `Com_select` 증가분이고, 시간을 재므로 general log는 끈다. 출력의 (1) ~ (8)은 위 예측의 번호와 같고, (0)은 기준으로 넣은 빈 트랜잭션이다. 결과 열은 `주문 수 / 상품 수`이고, 상품에 손대지 않은 경우는 `주문 n`만 찍는다. select는 세 회가 같으면 하나만 찍고, ms 열은 세 회의 시간이다.

```bash
# MbLab.java → sc/NPlusOneLab.java · run()
./gradlew -q mbLab -Pscenario=nplus1
```

<details>
<summary>답 펼치기</summary>

경우마다 예열 1회 뒤 3회. select 수는 세 번 모두 같았다([runbook ⑤ N+1](runbook.md#-n1--nplus1)).

```text
경우                    결과                   select  ms (3회)
(0) 빈 트랜잭션(기준)   -                           0  21.8 · 3.6 · 3.7
(1) 중첩 select         주문 100 / 상품 300       101  328.7 · 127.0 · 164.7
(2) 조인+resultMap      주문 100 / 상품 300         1  21.7 · 14.3 · 13.9
(3) lazy, 목록만        주문 100                    1  18.8 · 13.0 · 11.9
(4) lazy, 상품까지      주문 100 / 상품 300       101  100.6 · 100.1 · 101.1
(5) lazy, 3개만 손댐    주문 100 / 상품 9           4  12.3 · 10.5 · 11.9
(6) lazy, toString      주문 100 (toString)       101  85.1 · 79.9 · 77.4
(7) lazy, 트랜잭션 밖   주문 100 / 상품 300       101  93.6 · 115.1 · 103.6
(8) 조인+LIMIT 10       주문 4 / 상품 10            1  4.9 · 4.6 · 5.1
```

- (0)은 빈 트랜잭션이다. 트랜잭션을 열고 닫는 것만으로는 select가 0이다. 아래 숫자는 모두 매퍼가 보낸 것이다. 예열 뒤인데도 첫 회만 21.8ms였다. 15:48에 다시 돌렸을 때는 1.5 ~ 1.8ms였다. 볼 것은 시간이 아니라 0이다.
- (1) 중첩 select는 **101번**, (2) 조인은 **1번**이다. 시간은 두 실행에서 107 ~ 329ms 대 8 ~ 22ms다(329ms는 혼자 튄 회, [runbook ⑤ N+1](runbook.md#-n1--nplus1)).
- lazy는 **손댄 만큼** 나갔다. 목록만 쓰면 1번(3), 상품까지 다 세면 101번(4), 앞 3개만 세면 1 + 3 = 4번(5)이다. lazy는 N+1을 없애지 않는다. **미룰 뿐이다.**

</details>

### 4-1. 상품을 안 쓰는 `toString`도 상품을 읽었다

(6)이 101번인 것이 주의할 점이다. `Order.toString()`은 `"Order#" + id`만 돌려주고 상품에 손대지 않는다. 그런데도 주문마다 상품 select가 나갔다. 주문 하나에 `toString` 한 번이면 그 주문의 상품 select가 한 번 나간다. 100개를 찍으니 100번이었다.

MyBatis의 lazy 객체는 특정 메서드가 불리면 **아직 안 읽은 lazy 속성을 전부** 읽는다. 그 메서드 목록이 설정 `lazyLoadTriggerMethods`이고, 기본값은 `equals` · `clone` · `hashCode` · `toString`이다(MyBatis 3.5.19의 `Configuration`을 `javap`로 확인, [MyBatis 설정 문서](https://mybatis.org/mybatis-3/configuration.html#settings)). 메서드 몸통이 무엇을 쓰는지와 상관없다. 그래서 다음 코드도 N+1이 된다. 첫째만 (6)으로 쟀다. 나머지는 같은 트리거 목록에서 나온 추론이다(재지 않았다).

- 로그에 객체를 찍는다: `log.info("주문 {}", order)`
- `Set`에 담거나 `Map`의 키로 쓴다(`hashCode` · `equals`)
- 디버거가 변수 창에 객체를 보여 준다(`toString`)

### 4-2. 트랜잭션 밖에서도 lazy가 됐다

(7)은 예외 없이 101번이었다. 트랜잭션이 끝나 `SqlSession`이 닫힌 뒤에 상품에 손댔는데도 MyBatis가 select를 보냈다.

JPA에서는 같은 상황이 `LazyInitializationException`이다([JPA 노트 10-1절 메모장이 닫힌 뒤 프록시를 건드리면](../jpa/concept.md#10-1-메모장이-닫힌-뒤-프록시를-건드리면)). MyBatis는 세션이 닫혀 있으면 **실행기를 새로 만들어** 읽는다. 소스로 보면 이렇다.

1. [`ResultLoader`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/loader/ResultLoader.java#L78)가 원래 실행기가 닫힌 것을 보고 `newExecutor()`를 부른다. 처음 만든 스레드와 **다른 스레드**에서 손대도 마찬가지다.
2. 새 실행기의 트랜잭션은 mybatis-spring의 [`SpringManagedTransaction`](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/main/java/org/mybatis/spring/transaction/SpringManagedTransaction.java#L77)이다. 커넥션은 `DataSourceUtils.getConnection`으로 얻는다. 트랜잭션 밖이니 풀에서 빌린다.
3. select 하나를 읽고 나면 실행기를 닫아 커넥션을 풀에 돌려준다.

general log로도 그렇게 보였다([runbook ⑤ N+1](runbook.md#-n1--nplus1) 아래). 같은 실험을 1회, general log를 켜고(`-Pargs='--mb.reps=1 --mb.trace=true'`) 돌린 출력에서 (7)의 측정 회차 부분이다. 줄 앞 숫자는 3-1처럼 커넥션 번호다. 가운데 같은 줄은 runbook에서 줄였다.

```text
1353 Query | SET autocommit=0
1353 Query | SELECT id, customer FROM orders ORDER BY id
1353 Query | COMMIT
1353 Query | SET autocommit=1
1353 Query | SELECT id, order_id, product, qty FROM order_item WHERE order_...
1353 Query | SELECT id, order_id, product, qty FROM order_item WHERE order_...
… (같은 order_item select가 모두 100줄)
1353 Query | SELECT id, order_id, product, qty FROM order_item WHERE order_...
1353 Query | SET autocommit=0
```

트랜잭션이 `COMMIT` · `SET autocommit=1`로 끝난 뒤, 상품 select 100개가 **자동 커밋으로 하나씩** 나갔다. 커넥션 번호는 트랜잭션 때와 같았다. 풀이 방금 돌려받은 커넥션을 다시 내준 것이다.

그래서 이 100번은 원래 트랜잭션의 스냅숏이 아니라 **하나하나가 따로 된 읽기**다. 주문과 상품이 같은 시점의 데이터라는 보장이 없다. 그 사이 커밋된 변경이 보인다. 예외가 안 나니 편해 보이지만, 컨트롤러나 JSON 변환처럼 **트랜잭션 밖의 어디서든** N+1이 티 나지 않게 생긴다는 뜻이기도 하다.

### 4-3. 조인 + LIMIT은 주문을 자른다

(8)은 조인 쿼리에 `LIMIT 10`을 붙였다. "주문 10개"를 원했지만 **주문 4개, 상품 10개**가 왔다. `LIMIT`은 주문이 아니라 **조인 결과 행**을 센다. 한 주문이 3행이니 10행은 3 + 3 + 3 + 1이다. 넷째 주문은 상품 3개 중 **1개만** 들고 왔다. 예외도 경고도 없다.

조인 + `resultMap`은 N+1을 1로 줄이지만, 페이지를 자를 때는 "주문 id만 먼저 `LIMIT`으로 고르고, 그 id들로 상품을 읽는" 두 단계로 나눈다(재지 않았다). JPA의 같은 문제는 [JPA 노트 7-1절 컬렉션 fetch join + 페이징](../jpa/concept.md#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징)이다. JPA는 경고를 찍고 메모리에서 잘랐고, MyBatis는 SQL을 그대로 보내 **틀린 결과**를 준다.

MyBatis의 `RowBounds`로 페이지를 자르면 SQL에 `LIMIT`이 붙지 않는다. 결과를 받으면서 앞의 offset만큼 `rs.next()`로 건너뛴다. 메모리 페이징이다([`DefaultResultSetHandler.skipRows`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/resultset/DefaultResultSetHandler.java#L391) 소스).

### 4-4. 내 DB에서 select 세기

이 노트의 select 수는 MySQL 서버에서 셌다. 같은 일을 MySQL 클라이언트에서 직접 할 수 있다. 실험 컨테이너라면 이렇게 들어간다(비밀번호 `lab`).

```bash
# 설명용 명령 (레포에 없음) — 컨테이너 이름은 common/Box.java · NAME
docker exec -it mb-lab-mysql mysql -uroot -p
```

```sql
-- 설명용 예시 (레포에 없음) — 실제 코드는 common/Counter.java · Box.logOn()
SHOW GLOBAL STATUS LIKE 'Com_select';  -- 앱을 부르기 전과 뒤에 한 번씩
SET GLOBAL log_output = 'TABLE';       -- general log를 테이블에 남긴다
TRUNCATE mysql.general_log;
SET GLOBAL general_log = ON;           -- 앱에서 화면 하나를 부르고
SET GLOBAL general_log = OFF;
SELECT thread_id, command_type, LEFT(argument, 70)
  FROM mysql.general_log ORDER BY event_time;
```

`Com_select`의 두 값을 빼면 그동안 서버가 실행한 select 수다. general log는 문장을 하나하나 보여 준다.

**이 카운터와 로그는 서버 전체의 것이다.** 다른 연결이 있으면 그 문장도 섞인다. 이 노트를 검토하는 동안 여럿이 같은 컨테이너를 쓰자, 한 회만 INSERT가 10,019개로 찍힌 일이 있었다. 숫자가 혼자 튀면 `SHOW PROCESSLIST;`로 다른 연결이 있는지 본다. 혼자 쓰는 로컬 DB에서 센다. general log는 모든 연결의 모든 문장을 기록하니([MySQL 8.0 general log](https://dev.mysql.com/doc/refman/8.0/en/query-log.html)) 운영 DB에서는 켜지 않는다.

---

## 5. 1차 캐시 — 다른 커넥션이 바꾸면

MyBatis는 `SqlSession` 하나 안에서 같은 select를 같은 인자로 다시 부르면 DB에 가지 않고 앞의 결과를 돌려준다. **1차 캐시**(로컬 캐시, SqlSession local cache)다([MyBatis 문서 Local Cache](https://mybatis.org/mybatis-3/java-api.html#Local_Cache)). Spring에서 `SqlSession`은 트랜잭션 하나와 수명이 같다([캐시 노트 2-4절 MyBatis에도 캐시가 있다](../cache/concept.md#2-4-mybatis에도-캐시가-있다--1차-캐시) · [mybatis-spring 3.0.5 문서 원본](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/site/markdown/transactions.md)).

예제는 다시 2절의 회원 표 `member`(5행)다. `member` id=1의 이름은 `kim`이다. 같은 `findById(1)`을 두 번 부르고, **그 사이에 다른 커넥션**(자동 커밋)이 이름을 `kim-2`로 바꾼다(`CacheService.java`, 줄였다).

```java
// CacheService.java · inTx()가 부르는 twice()를 합쳐 줄임
@Transactional
public Object[] inTx(Runnable between) {
    Member a = mapper.findById(1);
    String first = a.getName();
    between.run();                 // 다른 커넥션: UPDATE ... 'kim-2'
    Member b = mapper.findById(1);
    return new Object[] {first, b.getName(), a == b};
}
```

> **예측.** 두 번째 select가 본 이름(`kim` · `kim-2`)과, 서버로 간 `findById` select 수(1 · 2)를 적는다.
> ① 트랜잭션 안([MySQL 기본 격리 수준](https://dev.mysql.com/doc/refman/8.0/en/innodb-transaction-isolation-levels.html#isolevel_repeatable-read) REPEATABLE READ) ② 트랜잭션 안, READ COMMITTED ③ 트랜잭션 없음 ④ READ COMMITTED, 두 select 사이에 같은 트랜잭션에서 매퍼로 **다른 행**(id=2)을 update ④' ④를 기본 격리 수준(REPEATABLE READ)으로 ⑤ 설정 `localCacheScope=STATEMENT`로 ①과 ②를 다시.

**실험 준비** — 실행할 때마다 `member`를 2절의 5행으로 다시 만들고, 회마다 id=1을 `kim`, id=2를 `lee`로 되돌리고 시작한다. 두 select 사이의 변경은 미리 열어 둔 별도 커넥션(자동 커밋)이 `UPDATE member SET name = 'kim-2' WHERE id = 1`로 한다. 경우마다 3회다. 기본값(`localCacheScope=SESSION`) 앱에서 ① ~ ④'를, `STATEMENT`로 띄운 앱에서 ⑤를 차례로 돌린다. 출력에서는 위 번호 대신 경우 이름이 찍힌다. 두 묶음 끝의 "첫 결과의 이름을 바꾸고 다시"는 [5-2 받은 객체를 고치면 캐시도 바뀐다](#5-2-받은-객체를-고치면-캐시도-바뀐다)에서 본다. 출력의 열 뜻은 출력 바로 아래에 있다.

```bash
# MbLab.java → sc/CacheLab.java · run()
./gradlew -q mbLab -Pscenario=cache
```

<details>
<summary>답 펼치기</summary>

경우마다 3회, 세 번 모두 같았다. 실행을 바꿔도 같았다([runbook ⑥ 1차 캐시](runbook.md#-1차-캐시--cache)).

```text
## localCacheScope=SESSION (기본값)
경우                          첫째   둘째   같음   조회 전체
트랜잭션 안 (REPEATABLE READ) kim    kim    true      1    1
트랜잭션 안 (READ COMMITTED)  kim    kim    true      1    2
   + 드라이버: SELECT @@session.transaction_isolation
트랜잭션 없음                 kim    kim-2  false     2    2
RC + 사이에 같은 세션 update  kim    kim-2  false     2    4
   + 드라이버: SELECT @@session.transaction_isolation
   + 드라이버: SELECT @@session.transaction_read_only
RR + 사이에 같은 세션 update  kim    kim    false     2    3
   + 드라이버: SELECT @@session.transaction_read_only
첫 결과의 이름을 바꾸고 다시  kim    바꿈   true      1    1

## localCacheScope=STATEMENT
경우                          첫째   둘째   같음   조회 전체
트랜잭션 안 (REPEATABLE READ) kim    kim    false     2    2
트랜잭션 안 (READ COMMITTED)  kim    kim-2  false     2    3
   + 드라이버: SELECT @@session.transaction_isolation
첫 결과의 이름을 바꾸고 다시  kim    kim    false     2    2
```

- 같음 = 두 select가 돌려준 `Member`가 같은 인스턴스(`==`)인가.
- 조회 = 서버가 받은 `SELECT ... FROM member WHERE id` 수(general log). 전체 = 서버가 실행한 SELECT 전부(`Com_select`). 전체가 더 큰 만큼은 드라이버가 보낸 select다("+ 드라이버" 줄). 격리 수준을 바꾸는 트랜잭션에는 `SELECT @@session.transaction_isolation`이 붙었다. Spring이 원래 격리 수준을 읽어 두었다가 끝나면 되돌리려고 묻는다([spring-jdbc 6.2.19 `DataSourceUtils`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/datasource/DataSourceUtils.java#L217) 소스). 매퍼 update 앞에는 3-1의 읽기 전용 확인이 붙었다.

| 경우                     | 둘째    | 조회 | 왜                                                     |
| ------------------------ | ------- | ---- | ------------------------------------------------------ |
| ① 트랜잭션 안, RR        | kim     | 1    | 1차 캐시가 답했다. DB에 가지 않았다                    |
| ② 트랜잭션 안, RC        | kim     | 1    | DB라면 `kim-2`를 줬겠지만, DB에 가지 않았다            |
| ③ 트랜잭션 없음          | kim-2   | 2    | 매퍼 호출마다 새 `SqlSession`. 캐시가 없는 것과 같다   |
| ④ RC + 같은 세션 update  | kim-2   | 2    | 매퍼 update가 캐시를 **통째로** 비웠다(다른 행인데도)  |
| ④' RR + 같은 세션 update | **kim** | 2    | 캐시는 비워졌다(조회 2). 다시 간 DB가 RR 스냅숏을 줬다 |
| ⑤ `STATEMENT`, RR        | **kim** | 2    | DB에 갔는데도 옛 값. RR의 스냅숏이다                   |
| ⑤ `STATEMENT`, RC        | kim-2   | 2    | DB에 갔고, RC는 최신 커밋을 보여 준다                  |

</details>

### 5-1. 옛 값의 이유는 둘이다

①과 ⑤ RR은 둘 다 `kim`(옛 값)이다. 그런데 이유가 다르다. ①은 select가 **1번**, ⑤ RR은 **2번**이다.

- ①: MyBatis 1차 캐시. 두 번째 select가 서버에 가지 않았다.
- ⑤ RR: MySQL의 REPEATABLE READ. 서버에 갔지만, 트랜잭션의 첫 읽기 때 찍힌 스냅숏을 다시 보여 줬다([트랜잭션 노트 6-3절 반복 불가능한 읽기](../transactions/concept.md#6-3-반복-불가능한-읽기--rc와-rr의-차이) · [MySQL 8.0 일관된 읽기](https://dev.mysql.com/doc/refman/8.0/en/innodb-consistent-read.html)).

그래서 "트랜잭션 안에서 다른 곳이 바꾼 값을 다시 읽고 싶다"면 `localCacheScope=STATEMENT`만으로는 안 된다. MySQL 기본 격리 수준에서는 캐시를 꺼도 옛 값이다. 다시 읽기가 정말 필요하면 그 읽기를 새 트랜잭션에서 하거나, `SELECT ... FOR UPDATE`(현재 읽기, [트랜잭션 노트 5-4절 스냅숏 읽기 vs 현재 읽기](../transactions/concept.md#5-4-스냅숏-읽기-vs-현재-읽기--mysql을-이해하는-열쇠))를 쓴다(이 노트에서는 재지 않았다). 원인을 가르는 법은 서버가 받은 select 수다. 1번이면 캐시, 2번이면 격리 수준이다.

④는 반대 방향의 사실이다. 같은 트랜잭션에서 **MyBatis로** INSERT · UPDATE · DELETE를 하면 1차 캐시가 비워진다. 바꾼 행이 달라도 비워진다([`BaseExecutor.update`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/BaseExecutor.java#L116)가 `clearLocalCache()`를 부른다, 소스). 그래서 흔한 "조회 → 매퍼로 수정 → 다시 조회"는 같은 트랜잭션이 고친 값을 읽는다. 캐시에 옛 값이 남는 것은 **MyBatis를 거치지 않은 변경**뿐이다. 다른 커넥션은 쟀고, 같은 트랜잭션의 `JdbcTemplate`은 재지 않았다(MyBatis의 update만 캐시를 비우므로 같은 결과일 것이다).

④를 READ COMMITTED로 잰 것은 캐시가 비워졌는지를 **이름으로** 보려고다. 다른 커넥션이 바꾼 `kim-2`는 RC에서만 보인다. 기본값 RR로 잰 ④'는 캐시가 비워졌는데도(조회 2) `kim`이었다. 다시 간 DB가 첫 읽기의 스냅숏을 줬다. 그러니 "같은 트랜잭션에서 아무 update나 하면 다른 커넥션의 변경이 보인다"는 RC에서만 맞다. 캐시가 비워졌는지는 이름이 아니라 select 수로 안다.

### 5-2. 받은 객체를 고치면 캐시도 바뀐다

"첫 결과의 이름을 바꾸고 다시"에서 기본값(`SESSION`)은 두 번째 select가 `바꿈`을 돌려줬다. 1차 캐시는 결과를 복사하지 않고 **같은 객체**를 준다(같음 `true`, [MyBatis 문서 Local Cache](https://mybatis.org/mybatis-3/java-api.html#Local_Cache)). 첫 결과를 화면용으로 고치면(마스킹 등), 같은 트랜잭션의 다음 조회도 고친 값을 받는다. DB에는 아무것도 쓰지 않았는데도 그렇다. `STATEMENT`에서는 새 객체라 `kim`이었다.

---

## 6. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** `' OR '1'='1`이 `${}` 매퍼에서 5행, `#{}` 매퍼에서 0행인 이유를, 서버가 받은 SQL 두 줄을 직접 써서 설명한다(2).
- [ ] `src/mb/.../app/MemberSort.java`의 `from` 몸통을 지우고, **노트를 닫고** 다시 쓴다. `-Pscenario=sql`의 (5)가 `age` · `newest`는 정렬하고 `SLEEP(0.2)`는 `거절:`을 찍는지 본다. 끝나면 `git restore`로 되돌린다(2-3). 흔한 틀린 답 둘도 (5)에 보인다. `valueOf(input)`을 쓰면 소문자 `age`도 거절된다. 모르는 입력에 기본값을 돌려주면 `거절:`이 사라진다.
- [ ] 3절 표의 (a) · (c) · (d)를 서버 문장 수로 설명한다. BATCH 실행기와 `rewriteBatchedStatements`가 각각 무엇을 줄이는지 말한다(3).
- [ ] `-Pscenario=nplus1`의 (6) `toString` 줄을 짚고, 상품을 쓰지 않는 `toString`이 왜 주문마다 select를 부르는지 `lazyLoadTriggerMethods`로 설명한다(4-1).
- [ ] 1차 캐시 표의 ①과 ⑤ RR을 select 수로 구별하고, 각각 무엇을 바꿔야 새 값을 읽는지 말한다(5-1).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                                     | 물어볼 것                                                                                                                             |
| ------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------- |
| 매퍼 XML의 `${...}`                                                      | 이 문자열은 어디서 오나? 사용자 입력이면 허용 목록을 거쳤나?(2-3)                                                                     |
| `LIKE '%${q}%'`                                                          | `LIKE CONCAT('%', #{q}, '%')`로 쓰면?(2-1)                                                                                            |
| `ORDER BY #{sort}`                                                       | 정렬이 실제로 되나? 서버는 `ORDER BY '문자열'`을 받는다(2-2)                                                                          |
| `IN (${ids})` · `IN (#{csv})`                                            | `<foreach>`로 쓰나? `#{csv}`는 오류 없이 첫 값만 맞춘다(2-4)                                                                          |
| 개수가 0일 수 있는 `<foreach>`                                           | 빈 목록이면 `IN` · `VALUES` 뒤가 비어 문법 오류다. 부르기 전에 거르나?(2-4)                                                           |
| 반복문 안의 `mapper.insert` 수천 번                                      | foreach(나눠서)나 BATCH + `rewriteBatchedStatements`는?(3)                                                                            |
| `ExecutorType.BATCH`를 쓰는데 접속 문자열에 rewrite 없음                 | 서버가 실행하는 INSERT 수는 그대로다. 드라이버 설정은? 켜기 전에 같은 접속의 upsert BATCH · 행 수를 세는 코드가 있는지 본다(3-2, 3-4) |
| `ExecutorType.BATCH` 매퍼 · `mybatis.executor-type=batch`                | 트랜잭션 안에서 부르나? 밖이면 모으지 않는다. 반환값은 행 수가 아니다(3-4)                                                            |
| upsert(`ON DUPLICATE KEY UPDATE`) · `INSERT IGNORE`에 `useGeneratedKeys` | 채워진 id를 믿어도 되나? rewrite를 켜면 flush 때 `Too many keys`로 실패한다(3-4)                                                      |
| 트랜잭션 밖 BATCH · 예외를 잡고 커밋하는 BATCH                           | 한 행이 실패하면 기본은 나머지가 들어가고 rewrite는 다 빠진다. 어느 쪽을 기대하나?(3-4)                                               |
| 개수 제한 없는 `<foreach>` 한 문장                                       | 최대 몇 행이 오나? 운영 DB의 `max_allowed_packet`은?(3-3)                                                                             |
| `<collection select=...>`로 목록 조회                                    | 목록이 N개면 select가 N + 1번이다. 조인 + `resultMap`은?(4)                                                                           |
| `fetchType="lazy"` 객체를 로그에 찍거나 `Set`에 담음                     | `toString` · `hashCode`가 lazy를 전부 읽는다(4-1)                                                                                     |
| 트랜잭션 밖에서 lazy 속성에 손댐(컨트롤러 · JSON 변환)                   | select마다 풀에서 커넥션을 빌려 따로 읽는다. 같은 시점이어야 하나?(4-2)                                                               |
| 조인 + `resultMap` 쿼리에 `LIMIT` · PageHelper · `RowBounds`             | `LIMIT`은 부모가 아니라 조인 행을 센다. `RowBounds`는 다 받아 메모리에서 건너뛴다. 부모 id를 먼저 자르나?(4-3)                        |
| `<where>` 안에 `<if>`뿐인 UPDATE · DELETE                                | 조건이 다 빠지면 전체 행이다. 빈 조건을 막나?(재지 않았다)                                                                            |
| 트랜잭션 안에서 같은 조회를 다시 해서 "최신 값" 확인                     | 1차 캐시와 RR 스냅숏이 둘 다 옛 값을 준다. 무엇을 기대하나?(5-1)                                                                      |
| 조회 결과 객체를 그 자리에서 고침                                        | 같은 트랜잭션의 다음 조회도 고친 객체를 받는다(5-2)                                                                                   |

---

## 7. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. `${}`는 값을 SQL에 그대로 붙인다. `' OR '1'='1`에서 `${}`는 5행 전체, `#{}`는 0행이었다. 평범한 입력에서는 두 매퍼가 똑같은 SQL을 보냈다.
2. Connector/J 기본 설정에서 서버는 `?`가 아니라 **값이 들어간 SQL**을 받는다. 드라이버가 이스케이프해 끼워 넣는다. MyBatis 로그의 `Preparing: … ?`는 드라이버에 넘기기 전 모양이다. `useServerPrepStmts=true`일 때만 `Prepare` · `Execute`로 나뉜다.
3. `ORDER BY #{column}`은 오류 없이 정렬이 안 된다(`ORDER BY 'age'`). SQL 조각 자리는 `${}` + 허용 목록이다. 정렬 칸에 넣은 `SLEEP(0.2)`는 행 5개에 1.01 ~ 1.02초를 썼다(3회). `IN (#{csv})`도 오류 없이 1행만 맞췄다. 목록은 `<foreach>`, 빈 목록은 문법 오류다.
4. 1만 행 반복문 insert는 서버 문장 **20,003개**, 6.9 ~ 7.5초였다(예열 뒤 3회). INSERT마다 드라이버의 읽기 전용 확인 select가 붙었다. `useLocalSessionState=true`면 10,003개, 3.7 ~ 5.2초(5.2초는 튄 한 회).
5. BATCH 실행기만으로는 서버 INSERT가 **1만 개** 그대로였다(3.4 ~ 3.5초). `rewriteBatchedStatements=true`를 더하면 INSERT 1개, 0.09 ~ 0.12초. foreach 한 문장은 0.21 ~ 0.34초. 네 방식 모두 id를 다 채웠다. 그 id는 드라이버가 행 수로 계산한 값이라 upsert · `INSERT IGNORE`에서는 틀린다. BATCH는 트랜잭션 안에서만 모은다.
6. 기본 설정의 foreach는 자리표시자 8만 개도 성공했다(드라이버가 문자열로 보낸다). 서버 쪽 준비문도 드라이버가 몰래 바꿔 성공했다. `max_allowed_packet`(256KB로 줄였을 때)에는 걸렸다. 나눠 보내면 된다.
7. 주문 100개: 중첩 select 101번, 조인 1번. lazy는 손댄 만큼(1 · 4 · 101번) 나간다.
8. lazy 객체에 `toString`만 불러도 101번이었다. 기본 `lazyLoadTriggerMethods`(`equals` · `clone` · `hashCode` · `toString`)가 전부 읽게 한다. 트랜잭션 밖에서도 예외 없이 읽었다. 풀에서 커넥션을 빌려 select마다 따로 읽은 것이다.
9. 조인 + `LIMIT 10`은 주문 4개, 넷째 주문은 상품 1개만 왔다. `LIMIT`은 조인 행을 센다.
10. 트랜잭션 안에서는 다른 커넥션이 바꿔도 두 번째 select가 옛 값이었다. 1차 캐시면 select 1번, RR 스냅숏이면 2번이다. 트랜잭션 밖은 새 값. 같은 세션의 매퍼 update는 다른 행이어도 캐시를 비웠다. 그래도 RR이면 옛 값이었다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                          | 언제 볼까                                                                                                                                                                                                                                                                    |
| -------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 2차 캐시(`<cache/>`, 매퍼 단위로 세션을 넘어 공유) | 매퍼 XML에서 `<cache/>`를 볼 때. 다른 곳의 변경을 모르는 캐시라 켜기 전에 이 노트 5절 1차 캐시를 본다. 서버(인스턴스)마다 따로이고, 다른 매퍼 XML이 같은 테이블을 바꿔도 모른다([MyBatis 문서 cache](https://mybatis.org/mybatis-3/sqlmap-xml.html#cache) 기준, 재지 않았다) |
| `flushCache="true"` · `useCache` 속성              | 특정 select만 캐시를 건너뛰게 하고 싶을 때. `flushCache`는 부를 때마다 1차 · 2차 캐시를 비우고, `useCache`는 2차 캐시에만 걸린다([MyBatis 문서 select](https://mybatis.org/mybatis-3/sqlmap-xml.html#select))                                                                |
| `aggressiveLazyLoading`                            | lazy 속성 아무거나 하나에 손대면 전부 읽히는 설정. 이 버전(3.5.19) 기본값은 꺼짐([MyBatis 설정 문서](https://mybatis.org/mybatis-3/configuration.html#settings))                                                                                                             |
| `<association>`(1:1)과 `columnPrefix`              | 조인 결과에 같은 열 이름이 겹칠 때                                                                                                                                                                                                                                           |
| `<resultMap>`에서 `<id>`를 빼면                    | 조인 결과가 이상하게 묶이거나 느릴 때. `<id>`가 묶는 기준이다                                                                                                                                                                                                                |
| `allowMultiQueries`                                | `;`로 문장 여러 개를 한 번에 보내고 싶을 때. 기본값은 꺼짐([Connector/J 문서](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-security.html))이고, 켜면 `${}` 자리에 문장을 하나 더 붙일 수 있다(둘 다 재지 않았다)                                         |
| `#{x}`가 `null`일 때 · `jdbcType`                  | 선택 조건을 받는 매퍼를 쓸 때. `name = NULL`은 0행이다(다시 돌려 확인). `<if>`나 `IS NULL`로 쓴다                                                                                                                                                                            |
| PageHelper · `RowBounds`와 `<collection>`의 조합   | 조인 + 페이징 도구를 쓸 때. 4-3 조인 + LIMIT과 같은 문제로 보이지만 확인하지 않았다                                                                                                                                                                                          |
| `BatchExecutorException`과 BATCH의 반환값          | BATCH에서 몇 행이 들어갔는지 알아야 할 때 → [실패 신호 노트 7-1 BATCH 실행기](../failure-signals/concept.md#7-1-batch-실행기--숫자도-실패-위치도-달라진다)                                                                                                                   |
| PostgreSQL 드라이버의 `reWriteBatchedInserts`      | PostgreSQL에서 BATCH를 빠르게 할 때([pgjdbc 문서](https://jdbc.postgresql.org/documentation/use/))                                                                                                                                                                           |
| `cachePrepStmts` · `prepStmtCacheSize`             | `useServerPrepStmts=true`를 운영에 켤지 정할 때([Connector/J 문서](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-performance-extensions.html))                                                                                                            |
| MyBatis 인터셉터(플러그인)로 SQL · 횟수 세기       | 서버 general log를 켤 수 없는 환경에서 select 수를 셀 때([MyBatis 문서 plugins](https://mybatis.org/mybatis-3/configuration.html#plugins))                                                                                                                                   |
| 동적 SQL(`<if>` · `<where>` · `<choose>`)          | 조건이 빠졌을 때 `WHERE`가 사라져 전체 행을 지우거나 읽는 사고를 리뷰할 때                                                                                                                                                                                                   |

**이 노트가 확인하지 못한 것**

- **실제 네트워크.** 앱과 MySQL이 같은 맥 안에 있다. 왕복 하나가 짧아서 반복문의 7초가 이 정도다. DB가 멀면 (a) · (c)는 왕복 수에 비례해 더 느려지고 (b) · (d)는 거의 그대로일 것이다(추론).
- **트랜잭션 밖 lazy가 커넥션을 빌리는 비용.** select마다 풀에서 빌리고 돌려주는 것은 소스와 general log로 봤다. 풀이 바쁠 때 기다리는 시간은 재지 않았다.
- **조인 + 페이지의 두 단계 쿼리.** 4-3 조인 + LIMIT의 고치는 법(부모 id를 먼저 자르기)은 재지 않았다.
- **디스크.** MySQL 데이터를 컨테이너 메모리에 뒀다. 커밋이 한 번뿐이라 3절 순위는 안 바뀔 것으로 보지만 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · general log · 단서
- 실험 코드: [`src/mb/java/com/example/demo/notes/mb/`](../../../src/mb/java/com/example/demo/notes/mb/README.md)
- 관련: [JPA 노트 8절](../jpa/concept.md#8-1만-건-insert--배치와-identity) — 같은 1만 행을 JPA로 · [쓰기 경로 노트 6-3절](../write-path/concept.md#6-3-배치마다-끼는-select-하나) — 배치마다 끼는 select · [캐시 노트 3-3절](../cache/concept.md#3-3-덤--mybatis-1차-캐시) — 1차 캐시 첫 측정 · [실패 신호 노트 7-1절](../failure-signals/concept.md#7-1-batch-실행기--숫자도-실패-위치도-달라진다) — BATCH의 반환값과 실패 위치

**이전 / 다음**

- 이전: [JPA 성능 — 쿼리가 몇 번 나가는가](../jpa/concept.md) — 같은 질문을 JPA로
- 다음: [시각이 9시간 어긋날 때](../datetime/concept.md) — 같은 순간이 드라이버 · MySQL · JSON을 지나며 바뀌는 글자
