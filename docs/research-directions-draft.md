# 연구 방향 검토 — 지난 노트에서 논문까지 (초안)

이 문서는 질문 세 개에 답해요. 논문이 무엇인지, 논문은 어떻게 만들어지는지, 그리고 지난 노트 가운데 논문으로 더 깊이 들어갈 만한 주제가 있는지예요.
"새로운 연구 질문"이 될 만한 후보도 몇 개 골랐어요.

- **만든 방법**: 각 노트의 concept.md를 다시 읽고, 주제마다 가까운 논문을 웹에서 찾아 서지 정보를 대조했어요(2026-12 기준).
- **문헌 표기**: 본문의 `[12]` 같은 번호는 6절 참고 문헌 번호예요. 6절에는 실제로 찾아 확인한 것에 **[확인함]**, 확인하지 못한 것에 **[미확인]**을 붙였어요.
- **측정 환경**: 노트들은 MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15 · OrbStack(Docker) 위에서 쟀어요. 실현성 판단도 이 기계를 기준으로 했어요.
- [다음 주제 후보](next-topics-draft.md)와 겹치는 내용은 되도록 피했어요. 필요할 때만 링크해요.
- **덧붙임(2026-12-12)**: 이 문서를 쓴 뒤에 끝낸 dual-write 노트를 3-10절과 4절 Q6으로 더했어요. 문헌은 그 노트 9절의 목록에서 가져왔고, 이번에 다시 열어 보지는 않았어요.
- **덧붙임(2026-12-15)**: 이 검토 뒤에 복제 지연(2026-12-12) · 쓰기 경로(2026-12-12) · 배포 생명주기(2026-12-15) · 관측 비용(2026-12-15) 노트를 끝냈어요. 이 넷은 아직 이 문서에서 검토하지 않았어요.

---

## 1. 논문이란 무엇인가

### 1-1. 한 줄 정의

논문은 **"새로 알게 된 것"을 다른 연구자가 확인하고 반박할 수 있는 형태로 적은 글**이에요.
중요한 건 "확인할 수 있는"이에요. 그래서 논문은 주장마다 근거(실험 · 증명 · 기존 문헌)를 붙이고, 어떤 조건에서 쟀는지 밝히고, 자기 결과의 한계도 스스로 적어요.

논문이 공식 기록이 되려면 보통 **피어 리뷰(peer review, 동료 심사)** 를 거쳐요.
같은 분야 연구자 3~5명이 원고를 읽고 "새로운가, 맞는가, 중요한가, 잘 썼나"를 평가해서 게재 여부를 정하는 절차예요(심사자는 대개 익명).

### 1-2. 시스템 분야 논문의 뼈대

컴퓨터 시스템(OS · DB · 네트워크 · 런타임) 논문은 거의 같은 순서로 쓰여요.

| 절 | 하는 일 | 처음 읽을 때 볼 것 |
| --- | --- | --- |
| 초록 (Abstract) | 문제 · 방법 · 주요 결과를 한 문단에 | 숫자 하나라도 있나 |
| 서론 (Introduction) | 왜 중요한지, 그리고 **기여(contributions)** 목록 | 끝부분의 "우리의 기여는 …" 글머리표 |
| 배경 (Background) | 읽는 데 필요한 기초 지식 | 아는 내용이면 건너뛰기 |
| 설계 · 방법 (Design / Method) | 무엇을 만들었고 어떻게 쟀나 | 그림 1~2개 |
| 평가 (Evaluation) | 기준선(baseline)과 비교한 실험 결과 | 그래프의 축 · 오차 막대 · 반복 횟수 |
| 관련 연구 (Related Work) | 기존 연구와 무엇이 다른가 | 다음에 읽을 논문 목록 |
| 타당성 위협 · 한계 (Threats to Validity / Limitations) | 결과가 틀릴 수 있는 이유를 스스로 적기 | 내 환경에도 적용되나 |
| 결론 (Conclusion) | 요약과 남은 질문 | 열린 질문 |

이 레포의 노트도 실은 절반은 이 꼴이에요. "한 장 요약"이 초록, "연구 지도"가 관련 연구, "이 노트가 확인하지 못한 것"이 한계 · 후속 연구에 해당해요.
빠진 것은 세 가지예요. **기여를 명시하기**, **반복 측정과 신뢰 구간**, 그리고 **기존 연구 대비 무엇이 새로운지 밝히기**예요.

### 1-3. 논문의 종류

| 종류 | 무엇을 내놓나 | 이 레포와의 거리 |
| --- | --- | --- |
| 연구 논문 (research paper) | 새 시스템 · 알고리즘 · 기법과 그 평가 | 멀어요. 새 기법이 필요해요 |
| 측정 연구 (measurement study) | 실제 시스템을 체계적으로 재서 새 사실을 밝힘 | **가까워요.** 노트가 하는 일의 확장판 |
| 경험 · 산업 논문 (experience / industry paper) | 현업에서 겪은 문제와 교훈, 실제 데이터 | 가까워요. 회사 경험이 재료 |
| 재현 연구 (reproducibility study) | 기존 논문의 결과를 다시 만들어 보고 맞는지 확인 | **가장 가까워요** |
| 서베이 · SoK | 흩어진 연구를 정리하고 분류함. SoK(Systematization of Knowledge)는 보안 학회에서 시작된 "지식 체계화" 논문 형식이에요 [17] | 읽을 거리로 좋아요. 쓰기는 문헌을 많이 읽은 뒤에 |
| 짧은 · 워크숍 논문 (short / workshop paper) | 4~6쪽짜리 초기 아이디어, 문제 제기, 예비 결과 | 첫 투고로 현실적이에요 |
| 도구 · 데모 논문 (tool / demo paper) | 쓸 만한 도구를 공개하고 사용법과 효과를 보임 | 실험 하네스를 다듬으면 가능해요 |

### 1-4. 기술 블로그와 무엇이 다른가

| | 기술 블로그 | 논문 |
| --- | --- | --- |
| 주장의 범위 | "내 환경에서 이랬다" | "이런 조건에서는 일반적으로 이렇다"와 그 조건 |
| 비교 대상 | 없거나 직전 버전 | 공정하게 맞춘 기준선(baseline) |
| 반복 · 분산 | 1회인 경우가 많음 | 반복 횟수, 분산, 신뢰 구간 |
| 기존 연구 | 링크 몇 개 | 관련 연구 절에서 차이를 논증 |
| 한계 | 거의 안 적음 | 별도 절로 적음 |
| 검증 | 독자 반응 | 피어 리뷰, 아티팩트 평가 |

블로그가 못한 게 아니에요. 목적이 달라요. 다만 **논문으로 가려면 "새로움을 논증하는 일"과 "통계적으로 믿을 만하게 재는 일"이 추가로 필요해요.**

---

## 2. 논문은 어떻게 만들어지나

### 2-1. 전체 흐름

```text
질문 ─▶ 문헌 조사 ─▶ 빈칸 확인 ─▶ 가설 ─▶ 실험 설계
                                              │
카메라 레디 ◀─ 심사 · 반박 ◀─ 투고 ◀─ 글쓰기 ◀─ 실험
   │
   └─▶ 아티팩트 평가(배지) ─▶ 발표 ─▶ 다른 사람의 재현
```

실제로는 한 방향으로 흐르지 않아요. 실험하다 질문이 바뀌고, 글을 쓰다 실험이 모자란 걸 알게 되는 일이 흔해요.

### 2-2. 문헌 조사 — 무엇이 이미 있나

- **Google Scholar**: 제목 · 키워드로 찾고, "인용한 문서(Cited by)"를 눌러 **이 논문을 인용한 새 논문**을 봐요.
- **DBLP**(dblp.org): 컴퓨터 과학 서지 데이터베이스예요. 저자 이름이나 학회 이름으로 그해 논문 전체 목록을 볼 수 있어요.
- **ACM Digital Library · USENIX 사이트**: 원문과 정확한 서지 정보(DOI · 쪽수)를 확인하는 곳이에요. USENIX 논문은 무료로 공개돼요.
- **인용 사슬 따라가기**: 좋은 논문 하나에서 **뒤로**(그 논문의 참고 문헌)와 **앞으로**(그 논문을 인용한 뒤의 논문) 가지를 뻗어요. Keshav는 문헌 조사를 할 때 최근의 많이 인용된 논문 3~5편으로 시작해 관련 연구 절과 자주 나오는 저자를 따라가라고 권해요 [1].

### 2-3. 빈칸 확인과 가설

"아무도 안 했다"는 주장은 거의 늘 틀려요. 더 현실적인 빈칸은 이런 것들이에요.

- 했지만 **다른 환경**에서 했다 (예: Linux 서버에서는 쟀지만 Java 표준 도구로는 안 쟀다)
- 했지만 **오래됐다** (예: JDK 21 이전, MySQL 5.x 시절)
- 했지만 **기법 단위**로만 쟀고 **기본 설정 그대로 쓰는 현장**은 안 쟀다
- 두 분야가 **따로따로** 했다 (예: 대기열 이론 따로, 커넥션 풀 실무 따로)

빈칸을 찾으면 틀릴 수 있는 문장으로 가설을 써요. "가상 스레드에서는 풀 대기 시간이 M/M/c 모델 예측과 ±10% 안에서 맞는다"처럼요.

### 2-4. 실험 설계 — 노트에서 한 단계 더

성능 측정은 생각보다 쉽게 틀려요. 이 분야에는 그 사실 자체를 다룬 논문이 많아요.

| 문헌 | 주요 교훈 |
| --- | --- |
| Georges 외, OOPSLA 2007 [4] | Java 성능은 실행마다 달라요(JIT · GC · 스레드 스케줄링). 평균 하나 대신 여러 번 실행하고 신뢰 구간으로 말해야 해요 |
| Kalibera · Jones, ISMM 2013 [5] | 몇 번 반복해야 원하는 정밀도가 나오는지 계산하는 방법. 결과는 "효과 크기 + 신뢰 구간"으로 보고해요 |
| Mytkowicz 외, ASPLOS 2009 [6] | 환경 변수 크기나 링크 순서 같은 사소한 설정이 결론을 뒤집을 만큼 결과를 바꿔요("측정 편향") |
| Barrett 외, OOPSLA 2017 [9] | VM 마이크로벤치마크의 상당수는 "워밍업 후 안정 상태"에 도달하지 않아요 |
| Traini 외, EMSE 2023 [10] | JMH 벤치마크 상당수가 안정 상태에 못 가고, 개발자가 정한 워밍업 횟수는 자주 틀려요 |
| Hoefler · Belli, SC 2015 [7] | 성능 결과 보고의 12가지 원칙. 표본 논문 다수가 기준을 못 넘었어요 |
| van der Kouwe 외, EuroS&P 2019 [8] | 벤치마크 결함 22가지를 정리하고, 상위 학회 논문도 평균 5개씩 갖고 있음을 보였어요 |
| Laaber 외, EMSE 2019 [11] · Bulej 외, ICPE 2020 [12] | 공유 환경(클라우드)에서 잡음이 얼마나 크고, 비교 대상을 동시에 돌리면 정확도가 얼마나 오르나 |

정리하면 실험 설계에는 최소한 이것들이 있어야 해요.

1. **기준선**: 무엇과 비교하나. 같은 조건으로 맞췄나.
2. **반복**: 실행 몇 번, 실행 안에서 측정 몇 번. 첫 실행(콜드)을 어떻게 다루나.
3. **분산 · 신뢰 구간**: 중앙값 하나 대신 범위나 95% 신뢰 구간.
4. **환경 공개**: CPU · 메모리 · OS · JDK · DB 버전, 전원 상태, 컨테이너 런타임, 설정 파일 전체.
5. **원자료 공개**: 그래프 뒤의 숫자와 스크립트.

이 레포의 runbook이 이미 4번과 5번을 상당 부분 하고 있어요. 1~3번을 보강하는 것이 논문 쪽으로 가는 첫걸음이에요.

### 2-5. 투고와 심사

- **학회(conference) vs 저널(journal)**: 컴퓨터 과학, 특히 시스템 분야는 다른 과학과 달리 **학회 논문이 주력**이에요. 1년에 한 번 마감이 있고, 몇 달 안에 결과가 나오고, 붙으면 학회에서 발표해요. 저널은 마감이 없고 심사가 길며, 수정 요청을 여러 번 주고받아요.
- **단일 맹검 · 이중 맹검(single / double blind)**: 단일 맹검은 심사자만 익명이에요. 이중 맹검은 저자도 가려요. 원고에서 자기 이름 · 회사 · 레포 링크를 지워야 해요.
- **반박(rebuttal)**: 일부 학회는 심사평을 먼저 보여 주고, 저자가 짧게 답할 기회를 줘요.
- **결과**: 학회는 대체로 채택(accept) · 탈락(reject)이고, 조건부 채택에는 **셰퍼드(shepherd)** 라는 심사자가 붙어 수정을 확인해요. 저널은 채택 · 소폭 수정(minor revision) · 대폭 수정(major revision) · 탈락으로 나뉘어요.
- **카메라 레디(camera-ready)**: 채택 뒤 심사평을 반영해서 내는 최종본이에요.

### 2-6. 아티팩트 평가

**아티팩트(artifact)** 는 논문 결과를 만든 코드 · 데이터 · 스크립트예요. 많은 시스템 학회가 채택된 논문의 아티팩트를 별도 위원회가 실제로 돌려 보고 **배지**를 붙여 줘요. ACM 기준(v1.1)으로는 이래요 [3]. 아래 두 줄의 용어(reproduced · replicated)는 2020년에 뜻이 서로 바뀌어서, 오래된 논문은 반대 뜻으로 쓰기도 해요.

| 배지 | 뜻 |
| --- | --- |
| Artifacts Available | 영구 보관소에 공개됨 |
| Artifacts Evaluated — Functional | 문서화돼 있고, 돌아가고, 논문의 주요 실험을 포함함 |
| Artifacts Evaluated — Reusable | 위보다 한 단계 높음. 다른 사람이 고쳐 쓸 수 있을 만큼 잘 정리됨 |
| Results Reproduced | 다른 팀이 저자의 아티팩트로 주요 결과를 다시 얻음 |
| Results Replicated | 다른 팀이 아티팩트 없이 새로 만들어 주요 결과를 얻음 |

반복 측정 문제를 다룬 연구도 있어요. Collberg · Proebsting은 ACM 논문 601편을 조사해 결과의 소스 코드를 구해서 빌드라도 할 수 있는지 확인했어요 [13]. 아티팩트 평가 제도는 이런 문제의식에서 퍼졌어요.

### 2-7. 이 레포의 주제와 맞닿은 학회

설명은 각 학회의 일반적인 성격이에요. 매년 범위와 규칙이 조금씩 바뀌니 투고 전에 그해 공고(Call for Papers)를 확인해야 해요.

| 학회 | 무엇을 다루나 | 이 레포에서 닿는 노트 |
| --- | --- | --- |
| OSDI · SOSP | 운영체제 · 시스템 전반의 최상위 학회. 새 시스템과 깊은 측정 연구 | durability · resilience |
| EuroSys | 유럽의 시스템 학회. 범위는 OSDI · SOSP와 비슷해요 | 전반 |
| NSDI | 네트워크로 연결된 시스템의 설계와 구현 | latency(헤지) |
| ATC | 실용적인 시스템 연구. USENIX ATC는 2025년이 마지막이었고 [15], 이후 ACM SIGOPS가 같은 약칭으로 이어 간다고 알려져 있어요(2차 자료) | 전반 |
| FAST · HotStorage | 파일 · 저장 장치(FAST), 저장 장치 워크숍(HotStorage) | durability |
| VLDB · SIGMOD · CIDR | 데이터베이스 최상위 학회(VLDB · SIGMOD), 비전 · 문제 제기 성격의 짧은 DB 학회(CIDR) | transactions · mysql · jpa |
| ICPE | 성능 공학. 산업 트랙과 아티팩트 트랙이 있어요 [16] | latency · thread-model · 1BRC |
| Middleware | 미들웨어 · 분산 플랫폼 | resilience · thread-model |
| OOPSLA · ECOOP | 프로그래밍 언어. JVM · JIT 측정 논문도 많이 실려요 | 1BRC |
| VEE · MPLR · ISMM | 가상 실행 환경(VEE), 관리형 런타임 · JVM(MPLR), 메모리 관리 · GC(ISMM) | 1BRC · thread-model |
| HotOS | 5~6쪽 남짓의 짧은 문제 제기 논문 워크숍. 메타스테이블 장애 논문이 여기서 나왔어요 [55] | resilience |
| ICSE · FSE · EMSE | 소프트웨어 공학. 오픈소스 코드를 대량으로 조사하는 경험 연구가 많아요 | jpa · transactions |

**워크숍(workshop)** 은 큰 학회 옆에서 열리는 작은 모임이에요. 분량이 짧고, 완성되지 않은 아이디어도 환영하고, 채택률이 높은 편이에요. 첫 논문으로 현실적인 자리예요.

### 2-8. 논문을 빨리 읽는 법 — Keshav의 3단계

S. Keshav의 "How to Read a Paper"(ACM SIGCOMM CCR, 2007)는 두 쪽짜리 글이에요 [1].

1. **1단계(5~10분)**: 제목 · 초록 · 서론 · 절 제목 · 결론 · 참고 문헌만 훑어요. 끝나면 다섯 가지(종류 · 맥락 · 타당성 · 기여 · 명료성)에 답할 수 있어야 해요. 대부분의 논문은 여기서 멈춰도 돼요.
2. **2단계(최대 1시간)**: 그림 · 그래프를 자세히 보고, 증명 같은 세부는 건너뛰어요. 모르는 참고 문헌에 표시해 둬요.
3. **3단계**: 논문을 **머릿속에서 다시 구현**해 보는 단계예요. 저자의 숨은 가정과 빠진 인용이 여기서 보여요. 재현 연구를 할 논문은 이 단계까지 가요.

### 2-9. 학교 밖 개발자가 갈 수 있는 길

- **arXiv 프리프린트**: arXiv는 심사 전 원고(프리프린트)를 올리는 공개 저장소예요. 처음 올리거나 새 분야에 올릴 때는 **인증(endorsement)** 이 필요해요. 기관 이메일만으로는 부족하고, 자동 인증이 안 되면 그 분야에 이미 글을 올린 저자에게 개인 인증을 받아야 해요 [2]. 2026년 1월에 정책이 갱신됐다는 공식 블로그 글이 있지만 세부 내용은 확인하지 못했어요.
- **워크숍 · 산업 트랙**: 예를 들어 ICPE 2026 산업 트랙은 이중 맹검이 아니었고, 10쪽 이내였어요 [16]. 회사 경험을 쓰기 좋은 자리예요.
- **재현 연구 · 아티팩트**: 일부 학회는 재현 연구를 따로 받아요. 남의 아티팩트를 평가하는 위원회에 학생 · 실무자가 참여하기도 해요.
- **블로그 → 논문**: 실제 사례가 있어요. Kleppmann의 Hermitage(격리 수준 테스트 모음, 2014)는 깃허브 프로젝트로 시작했고 [29], Jepsen의 Kingsbury는 학계 연구자와 함께 PVLDB에 Elle 논문을 냈어요 [30]. 블로그 → 반복 측정 → 문헌 정리 → 학계 협업으로 이어진 길이에요.
- **학계와 협업**: 관련 논문 저자에게 "당신 논문의 X를 Java 환경에서 재현했더니 Y였다"는 짧은 메일과 원자료를 보내는 것이 가장 자연스러운 시작이에요.
- **국내**: 한국정보과학회(KIISE)가 여름에 **KCC**(한국컴퓨터종합학술대회), 12월에 **KSC**(한국소프트웨어종합학술대회)를 열어요 [19]. 학술지 **정보과학회 컴퓨팅의 실제 논문지**는 학계와 산업계의 소통을 목표로 내세우고, 시스템 구현과 평가 · 분석을 다뤄요 [18]. 국내 학술대회는 짧은 논문을 받는 경우가 많아 첫 투고로 부담이 적어요.

---

## 3. 주제별 검토

### 3-0. 한눈에

| 노트 | 판정 | 한 줄 이유 |
| --- | --- | --- |
| spring-fundamentals | 깊이 공부 · 새 질문 낮음 | 프레임워크 사용법이에요. 연구 대상이 되기 어려워요 |
| thread-model | 깊이 공부 + 측정 연구 · 새 질문 **중간** | 가상 스레드를 엄밀하게 잰 피어 리뷰 연구가 아직 적어요 |
| transactions | 재현 연구 · 새 질문 낮음~중간 | 이상 현상 자체는 잘 밝혀졌어요. Spring 생태계 쪽 경험 연구는 여지가 있어요 |
| mysql-query-tuning | 깊이 공부 · 새 질문 낮음 | 옵티마이저는 수십 년 된 연구 분야예요 |
| one-billion-rows | 깊이 공부 · 소규모 재현 · 새 질문 낮음 | 결과가 기존 문헌과 잘 맞아요. 오히려 재현의 좋은 예예요 |
| jpa | 경험 연구 · 새 질문 낮음~중간 | ORM 안티패턴 연구는 있어요. 최신 Spring Data JPA 기준은 드물어요 |
| durability | 재현 연구 · 새 질문 **중간** | macOS 개발 환경 컨테이너의 flush 의미는 정리된 자료가 거의 없어요 |
| resilience | 깊이 공부 · 새 질문 낮음~중간 | 장애 연구는 많아요. Java 클라이언트 기본값 조사 정도가 여지예요 |
| latency | 재현 연구 · 새 질문 **중간** | 이론은 확립됐고, 흔한 도구 · 지표 스택에서의 체계적 측정이 비어 있어요 |
| dual-write | 깊이 공부 + 작은 경험 연구 · 새 질문 **낮음~중간** | 패턴은 잘 알려졌어요. 흔한 릴레이 구현이 워커를 늘릴 때 어떻게 깨지는지는 정리된 자료가 드물어요 |

공통으로 주의할 점부터 적어 둘게요. 이 기계는 4코어 노트북이라 **터보 부스트 · 열 때문에 클럭이 내려가고**, 전원(AC · 배터리)과 백그라운드 작업(Spotlight 색인 · 백업)에 따라 숫자가 흔들려요. 부하 생성기와 서버와 DB가 **같은 4코어를 나눠 쓰고**, OrbStack 컨테이너는 VM 위에서 돌아서 CPU · 디스크 동작이 실제 Linux 서버와 달라요. 그래서 이 기계의 결과는 **절대값보다 비율과 경향으로** 말해야 하고, 논문이라면 이 점을 한계 절에 적어야 해요.

### 3-1. spring-fundamentals (짧게)

- **노트가 보인 것**: IoC · DI, 빈 생명주기, 프록시, 디스패처 서블릿의 흐름.
- **가까운 문헌**: 이 주제는 논문보다 공식 문서의 영역이에요. 굳이 잇자면 시작 시간을 줄이는 AOT 연구로 GraalVM 네이티브 이미지의 빌드 시 초기화 논문이 있어요 [44].
- **판정**: 깊이 공부. 새 질문 가능성 낮음. 시작 시간 측정은 다음 주제 후보의 "배포 생명주기"와 겹쳐요.

### 3-2. thread-model — Tomcat 스레드와 가상 스레드

- **노트가 보인 것**: Tomcat의 대기열 세 개(커널 backlog · executor 큐 · 워커 풀)가 꽉 찼을 때 증상이 각각 다르다는 것. JDK 21에서 `synchronized` 안의 블로킹이 가상 스레드를 캐리어에 묶는(pinning) 현상(20개 요청이 8 → 8 → 4로 처리). 가상 스레드는 병목을 없애지 않고 커넥션 풀로 옮긴다는 것.
- **가까운 문헌**:
  - Welsh 외, SEDA, SOSP 2001 [20] — 단계별 큐로 과부하를 다루는 서버 구조. "큐가 어디에 있고 언제 차는가"를 설계 대상으로 삼은 고전이에요.
  - von Behren 외, "Why Events Are a Bad Idea", HotOS 2003 [21] — 스레드도 구현만 좋으면 이벤트 방식만큼 확장된다는 주장. 가상 스레드가 바로 그 "좋은 스레드 구현"의 현대판이에요.
  - JEP 444(가상 스레드, JDK 21) [22] · JEP 491(`synchronized` pinning 제거, JDK 24) [23] — 노트의 pinning 관찰과 해결책의 1차 자료예요.
  - Beronić 외, MIPRO 2021 [24] · Lasić · Beronić, MIPRO 2024 [25] — 가상 스레드를 잰 학술 논문이에요. 2024년 논문은 DB 중심 서버 앱을 다뤘지만 스스로 예비 결과라고 밝혀요(본문은 못 봤어요).
- **더 깊이 가려면**: SEDA 논문의 과부하 그래프(부하를 올릴 때 응답 시간과 거절 비율)를 Tomcat 플랫폼 스레드 · 가상 스레드로 다시 그려 보세요. `acceptCount` · `maxConnections` 실험을 열린 루프 부하로 다시 하면 노트의 결과가 대기열 이론과 이어져요.
- **새 질문 여지 — 중간**: 가상 스레드 + JDBC 커넥션 풀은 실무 질문이 많은데, 찾은 자료는 대부분 벤더 블로그(예: MariaDB의 JDBC 벤치마크 [26])예요. 반복 · 신뢰 구간 · 대기열 모델 비교까지 한 연구는 찾지 못했어요. 4절 후보 Q2로 이어 가요.
- **실현성**: 높음. 다만 앱 · DB · 부하기가 4코어를 나눠 쓰니 코어 고정이 어렵고, JDK 24 이상 비교에는 새 JDK 다운로드가 필요해요.

### 3-3. transactions — 격리 수준과 락

- **노트가 보인 것**: MySQL REPEATABLE READ에서 갱신 분실이 일어나고(최종 80), PostgreSQL은 직렬화 에러를 내요. MySQL에서 SELECT는 2건인데 UPDATE는 3건(팬텀). `synchronized` + `@Transactional`로 재고 50개에 98건 판매. 풀 10개에 REQUIRES_NEW 동시 10개면 전원 실패.
- **가까운 문헌**:
  - Berenson 외, "A Critique of ANSI SQL Isolation Levels", SIGMOD 1995 [27] · Adya 박사 논문 1999 [28] — 표준 격리 수준 정의의 빈틈과, 그래프로 다시 정의한 이상 현상(G0 · G1 · G2 등). 노트 3절 표의 이론적 뿌리예요.
  - Hermitage [29] · Jepsen MySQL 8.0.34 분석(2023) [31] · Elle, PVLDB [30] — **노트의 MySQL 갱신 분실은 이미 알려진 결과예요.** Jepsen은 MySQL RR이 갱신 분실 등 여러 이상 현상을 허용한다고 보고했어요.
  - Cahill 외, SIGMOD 2008 [32] · Ports · Grittner, PVLDB 2012 [33] — PostgreSQL SERIALIZABLE의 SSI 구현. 노트 6-5절에서 PG가 직렬화 실패를 낸 이유예요.
  - Bailis 외, "Feral Concurrency Control", SIGMOD 2015 [34] · Warszawski · Bailis, ACIDRain, SIGMOD 2017 [35] · Tang 외, "Ad Hoc Transactions", SIGMOD 2022 [36] — DB 트랜잭션 대신 **앱 코드로 동시성을 다루는 관행**과 그 버그를 실제 오픈소스에서 센 연구예요. Feral은 Rails 앱 67개, ACIDRain은 쇼핑몰 앱 12개에서 재고 · 상품권 공격 22개를 찾았어요.
- **더 깊이 가려면**: Elle 논문을 3단계까지 읽고, 노트의 두 세션 실험을 Adya 표기(G-single · G2-item 등)로 다시 분류해 보세요. ACIDRain의 재고 공격 시나리오를 노트 13절의 재고 실험과 나란히 놓으면 좋은 글이 돼요.
- **새 질문 여지 — 낮음~중간**: DB 쪽은 낮아요. Jepsen · Hermitage가 꾸준히 갱신하고 있어요. 대신 **Spring · JPA 생태계에서의 "야생 동시성 제어"** 는 여지가 있어요. Feral은 Rails, ACIDRain은 PHP 쇼핑몰 중심이었어요. Tang 외 논문이 Java 앱을 포함했는지는 확인하지 못했으니, 시작 전에 그 논문의 대상 목록부터 봐야 해요. 4절 Q5.
- **실현성**: 높음. 코드 조사 중심이라 부하 실험이 거의 필요 없어요.

### 3-4. mysql-query-tuning — 인덱스와 옵티마이저

- **노트가 보인 것**: 실행 계획 읽기, 인덱스를 못 타는 패턴, LATERAL로 건수에 비례해 느려지는 증상, CTE 병합, 통계와 힌트.
- **가까운 문헌**:
  - Selinger 외, SIGMOD 1979 [37] — 비용 기반 옵티마이저의 출발점. 노트 7절 "비용 · 통계 · 추정"의 원전이에요.
  - Leis 외, "How Good Are Query Optimizers, Really?", PVLDB 2015 [38] — 실제 데이터로 만든 JOB 벤치마크로, 문제는 비용 모델보다 **행 수 추정(cardinality estimation)** 이라는 걸 보였어요.
  - Graefe, "Modern B-Tree Techniques", 2011 [39] — B+Tree의 거의 모든 것을 정리한 200쪽 서베이.
  - Van Aken 외, OtterTune, SIGMOD 2017 [40] — 머신러닝으로 DB 설정값을 튜닝하는 연구.
- **더 깊이 가려면**: Leis 논문의 주요 그림(추정 행 수 대 실제 행 수의 오차 분포)을 MySQL 8.0의 `EXPLAIN ANALYZE`로 노트의 주문 데이터에 대해 그려 보세요. "추정이 얼마나 틀리고, 틀릴 때 계획이 어떻게 바뀌나"는 현업에 바로 쓰이는 공부예요.
- **새 질문 여지 — 낮음**: 수십 년 된 분야이고 경쟁이 치열해요. 노트북 한 대, 50만 행 데이터로 새로운 기여를 내기는 어려워요.
- **실현성**: 재현 공부는 높음. 연구로는 낮음.

### 3-5. one-billion-rows — 1BRC로 배운 JVM

- **노트가 보인 것**: V0 30초 → V5 0.85초(1억 행). 10억 행(13.3GB, RAM 8GB보다 큼)에서는 mmap 버전(V5)이 page fault 324만 번으로 `read()` 버전(V6)보다 약 3배 느렸어요. 네이티브 이미지가 가장 빨랐어요(7.6초).
- **가까운 문헌**:
  - Morling의 1BRC 결과 정리(2024) [41] — 원 대회. 8코어 서버에서 1위 약 1.5초였어요.
  - Crotty · Leis · Pavlo, "Are You Sure You Want to Use MMAP in Your DBMS?", CIDR 2022 [42] — mmap이 버퍼 풀을 대신할 수 없는 이유. **노트의 9절(파일이 RAM보다 클 때 mmap이 진다)은 이 논문 주장의 작은 재현**이에요. 다만 논문은 Linux, 노트는 macOS예요.
  - Langdale · Lemire, "Parsing Gigabytes of JSON per Second", VLDB Journal 2019 [43] — SIMD로 파싱하는 simdjson. 노트의 SWAR 기법이 한 단계 더 가면 여기예요.
  - Barrett 외, OOPSLA 2017 [9] · Blackburn 외(DaCapo Chopin), ASPLOS 2025 [14] — JIT 워밍업과 GC 비용을 제대로 재는 법. Blackburn 외는 작은 힙에서 GC 비용이 2배를 넘는다고 보고했어요.
- **더 깊이 가려면**: Crotty 논문의 그래프 하나(파일 크기가 메모리를 넘을 때 mmap 대 명시적 I/O 처리량)를 Java로 파일 크기만 바꿔 가며 다시 그려 보세요. 4GB · 6GB · 8GB · 10GB · 13GB로 나눠 재면 어디서 꺾이는지 보여요.
- **새 질문 여지 — 낮음**: 결과가 기존 문헌과 잘 맞아요. 그 자체로 좋은 신호예요. "macOS에서 Java mmap이 Linux와 어떻게 다른가"는 작은 측정 글감이지만, OS 차이 비교에는 Linux 기계가 필요해요.
- **실현성**: 높음. 다만 **열 · 페이지 캐시 상태**가 결과를 크게 흔들어요. 회차마다 캐시를 비웠는지, 첫 실행을 뺐는지를 꼭 적어야 해요.

### 3-6. jpa — 쿼리가 몇 번 나가는가

- **노트가 보인 것**: N+1(SQL 201번 → join fetch로 1번, 약 20배). IDENTITY 전략은 배치가 안 돼서 1만 건 INSERT가 4초대, JdbcTemplate 배치 + 재작성은 0.22초. 컬렉션 fetch join + 페이징은 메모리에서 페이징.
- **가까운 문헌**:
  - Chen 외, ICSE 2014 [45] — ORM 성능 안티패턴을 정적 분석으로 찾고 영향도로 순위를 매긴 연구. 대상에 Java(Hibernate) 앱이 들어 있어요.
  - Yang 외, "How Not to Structure Your Database-Backed Web Applications", ICSE 2018 [46] — Rails 앱 12개의 성능 이슈 200여 개에서 안티패턴 9가지를 뽑았어요.
  - Cheung 외, Sloth, SIGMOD 2014 [47] — 쿼리를 지연 실행해 자동으로 묶는 기법. N+1을 언어 · 컴파일러 차원에서 푼 연구예요.
- **더 깊이 가려면**: Yang 외 논문의 안티패턴 9가지를 Spring Data JPA로 하나씩 재현해 "Rails에서 나온 분류가 JPA에도 맞나"를 표로 정리해 보세요. 좋은 공부이자 좋은 블로그 글이에요.
- **새 질문 여지 — 낮음~중간**: Hibernate 6 · Spring Boot 3 시대의 오픈소스 프로젝트에서 N+1 · OSIV · IDENTITY 배치 문제가 얼마나 흔한지는 최신 자료가 드물어 보여요. 다만 이건 측정이 아니라 **코드 조사(마이닝)** 연구라서 요구하는 기술이 달라요.
- **실현성**: 높음.

### 3-7. durability — 커밋 한 번이 디스크에 닿기까지

- **노트가 보인 것**: macOS에서 `FileDescriptor.sync()` 32µs, `FileChannel.force()`(F_FULLFSYNC) 20.9ms. PostgreSQL · MySQL 그룹 커밋. OrbStack 컨테이너 안의 FLUSH는 0.5ms라서 맥의 F_FULLFSYNC가 아니라 **배리어 수준으로 처리될 가능성**이 있다(확신도 중간)는 추정.
- **가까운 문헌**(노트 12절 연구 지도에 이미 대부분 있어요):
  - Pillai 외, ALICE, OSDI 2014 [48] · Zheng 외, FAST 2013 [49] · Zheng 외, OSDI 2014 [50] · Rebello 외, ATC 2020 [51] — 앱의 크래시 일관성, 소비자 SSD의 전원 장애, DB의 전원 장애, fsync 실패 후 복구.
  - Won 외, "Barrier-Enabled IO Stack for Flash Storage", FAST 2018 [52] — 순서용 배리어로 flush를 대신하는 연구로, 한국 연구진이 썼고 최우수 논문상을 받았어요. 노트 11절의 "배리어로 바뀌었을 가능성"과 같은 개념이에요.
  - vDrive(TRIOS 2015로 보임) [53] — 가상 디스크에서 게스트와 호스트의 flush가 겹쳐 생기는 비용을 다룬 연구예요.
- **더 깊이 가려면**: Won 외 논문을 3단계로 읽으면 노트 5절(`F_BARRIERFSYNC`)과 11절이 하나로 이어져요. 노트 13-3절의 "다음 실험" 표가 이미 좋은 연구 계획이에요.
- **새 질문 여지 — 중간**: "macOS 개발 환경의 컨테이너 런타임(Docker Desktop · OrbStack 등)에서 게스트의 fsync가 호스트에서 무엇이 되나"는 정리된 자료를 찾지 못했어요. 개발자가 로컬에서 잰 커밋 수치를 근거로 쓰는 일이 흔해서 실용적 가치도 있어요. 4절 Q4.
- **실현성**: 중간. 추적에는 sudo가 필요하고, 다른 런타임을 비교하려면 설치(다운로드)가 필요하고, "정말 매체까지 갔나"를 확정하려면 **전원 차단 실험**이 필요해요. 전원 차단은 이 노트북에서 하면 안 돼요.

### 3-8. resilience — 타임아웃 · 풀 · 재시도 · 서킷 브레이커

- **노트가 보인 것**: 설정 없는 HTTP 클라이언트 6종 중 5종이 120초가 지나도 기다렸어요. 읽기 타임아웃은 바이트 사이 간격이라 조금씩 흘리는 서버에는 무력했어요. 1.2배 과부하에서 재시도하면 서버 일의 75%가 헛일이었어요.
- **가까운 문헌**:
  - Bronson 외, "Metastable Failures in Distributed Systems", HotOS 2021 [55] · Huang 외, "Metastable Failures in the Wild", OSDI 2022 [56] — 원인이 사라져도 스스로 회복하지 못하는 장애. Huang 외는 11개 조직의 사례 22건을 분석했어요. **노트 8-2절의 재시도 과부하는 이 현상의 작은 재현**이에요.
  - Gunawi 외, "Why Does the Cloud Stop Computing?", SoCC 2016 [57] — 공개된 서비스 장애 수백 건의 원인 분석.
  - Dai 외, "Understanding Real-World Timeout Problems in Cloud Server Systems", IC2E 2018 [58] — 타임아웃 버그 156건 조사. 저자 슬라이드에 따르면 81%가 잘못된 타임아웃 값이나 타임아웃 검사 누락이었어요.
  - Stoica 외, 재시도 버그 연구, SOSP 2024 [59] — Java 앱 8개에서 재시도 버그를 정적 분석 · LLM · 기존 단위 테스트로 찾았어요.
- **더 깊이 가려면**: Huang 외 논문의 "유지 효과(sustaining effect)" 개념으로 노트 8-2절을 다시 해석하고, 부하를 원래대로 돌려도 회복하지 않는 조건을 찾아보세요.
- **새 질문 여지 — 낮음~중간**: 장애 자체는 많이 연구됐어요. 노트 3절의 발견(**Java HTTP 클라이언트의 기본 타임아웃이 대부분 무한**)을 넓혀 "주요 Java 클라이언트 · 드라이버 · 풀의 기본값 목록 + 오픈소스 Spring 프로젝트가 그 기본값을 그대로 쓰는 비율"을 조사하는 것은 작은 경험 연구가 될 수 있어요. Dai 외가 가장 가까운 선행 연구예요.
- **실현성**: 높음.

### 3-9. latency — 꼬리 지연 · 조정된 누락 · 이용률의 벽

- **노트가 보인 것**: 닫힌 루프로 재면 1.5초 멈춤이 p99 2.42ms로 보이고, 열린 루프로 재면 1,234ms. 이용률 50% → 90%에서 p99가 5.1배. 헤지는 한가할 때 p99를 63.9 → 12.9ms로 줄였지만, 이용률 61%에서는 추가 요청이 96%로 번져 p99 1.7초로 무너졌어요. 서버 4대의 p99를 평균 내면 53.3ms(정답 200ms).
- **가까운 문헌**:
  - Schroeder · Wierman · Harchol-Balter, "Open Versus Closed: A Cautionary Tale", NSDI 2006 [61] — 같은 부하에서도 열린 모델의 평균 응답 시간이 닫힌 모델보다 10배 넘게 클 수 있음을 보였어요. **조정된 누락의 이론적 배경**이에요.
  - Tene, "How NOT to Measure Latency"(2015 강연) [62] — 조정된 누락이라는 이름을 퍼뜨린 강연. 논문은 아니에요.
  - Kogias 외, Lancet, ATC 2019 [63] · Zhang 외, Treadmill, ISCA 2016 [64] — 꼬리 지연을 통계적으로 믿을 만하게 재는 부하 도구. 기존 부하 도구의 설계 결함을 지적해요.
  - Li 외, "Tales of the Tail", SoCC 2014 [65] — 하드웨어 · OS · 앱 수준의 꼬리 원인. 이용률 50% → 95%에서 p99가 약 10배 늘었다고 보고했어요(노트의 5.1배는 90%까지).
  - Fruth 외, "Tell-Tale Tail Latencies", TPCTC 2021 [66] — **Java 기반 벤치마크 하네스가 꼬리 지연 관찰을 왜곡할 수 있다**는 연구. Java 부하 도구 문제와 가장 가까운 학술 선행 연구예요.
  - Dean · Barroso, "The Tail at Scale", CACM 2013 [60] · Vulimiri 외, "Low Latency via Redundancy", CoNEXT 2013 [67] · Primorac 외, "When to Hedge", NSDI 2021 [68] — 중복 요청은 어떤 부하 임계값 아래에서만 이득이라는 것, 그리고 현실적인 많은 경우 헤지가 이득이 없다는 것. **노트 7-2절의 붕괴와 같은 방향**이에요. Dean · Barroso는 헤지 요청을 널리 알린 글이에요.
  - Masson 외, DDSketch, PVLDB 2019 [69] · Gan 외, moments sketch, PVLDB 2018 [70] · Dunning · Ertl, t-digest [71] — 합칠 수 있는 백분위수 요약 구조. 노트 8절의 "p99는 평균 내지 않는다"의 해법 쪽 연구예요.
- **더 깊이 가려면**: Schroeder 외 논문의 열린 · 닫힌 비교 그래프를 노트의 실험 코드로 다시 그려 보세요. 이 문서가 추천하는 첫걸음이에요(5절). 노트 6-3절의 "들쭉날쭉함이 기다림을 만든다"는 킹먼 근사의 원 논문 [73]과 교과서 [74]로, 10-4절의 "두 개 골라 덜 바쁜 쪽으로"는 Mitzenmacher [75]로 이어져요.
- **새 질문 여지 — 중간**: 이론은 확립됐어요. 비어 있는 곳은 **"현업이 실제로 쓰는 도구와 기본 설정이 얼마나 틀리나"를 반복 · 신뢰 구간과 함께 체계적으로 잰 자료**예요. 2026년에 k6 · Gatling · JMeter · Locust를 같은 시나리오에 돌리고 프로세스를 3초 멈춰 조정된 누락을 보여 준 공개 저장소가 있지만 [76], 대부분 1회 실행이고 피어 리뷰를 거치지 않았어요. 4절 Q1 · Q3.
- **실현성**: 높음. 다만 부하기와 서버가 같은 기계에 있으면 **부하기 자신이 멈추는 것**(노트 6-5절)도 측정 오차가 돼요. 논문이라면 부하기를 다른 기계에 두거나, 최소한 부하기의 지연을 따로 재서 보고해야 해요.

### 3-10. dual-write — 아웃박스 · 멱등 키 · 낙관적 락 (덧붙임)

- **노트가 보인 것**: 트랜잭션 안에서 보내면 `kill -9` 60번 중 41번에서 유령 메시지가 생겼어요. 커밋 뒤에 보내면 12번에서 메시지를 잃었고, 아웃박스는 유실 0 대신 33번에서 중복을 냈어요. MySQL에서 `FOR UPDATE` 릴레이 8개를 돌리면 데드락이 났고, 보낸 뒤 밀려난 묶음이 다시 나가 중복이 "10 × 밀려난 수"만큼(2회 실행에서 120 · 110건) 생겼어요. `(status, id)` 보조 인덱스를 빼면 데드락이 0이 됐고, READ COMMITTED로는 사라지지 않았어요. 결제 API는 키를 결제 전에 찜해야 하고, 임대를 10ms로 짧게 잡으면 살아 있는 요청을 넘겨받아 20건에 PG 승인이 40 · 39번 났어요.
- **가까운 문헌**:
  - Helland, "Life beyond Distributed Transactions", CIDR 2007 [78] · "Idempotence Is Not a Medical Condition", ACM Queue 2012 [79] — 큰 시스템은 분산 트랜잭션 대신 반복될 수 있는 메시지와 멱등으로 간다는 입장 글.
  - Saltzer · Reed · Clark, "End-to-End Arguments in System Design", TOCS 1984 [80] — 노트 6-4절의 "키를 PG까지 넘기기"의 원리.
  - Kleppmann, _Designing Data-Intensive Applications_, 2017, 11 · 12장 [81] — 두 번 쓰기, CDC, 요청 ID로 중복 거르기.
  - Garcia-Molina · Salem, "Sagas", SIGMOD 1987 [82] — 여러 서비스에 걸친 일을 보상으로 되돌리는 모델. 노트 10-4절이 다음 실험으로 남긴 주제예요.
  - Laigner 외, "Data Management in Microservices", PVLDB 2021 [83] — 마이크로서비스에서 데이터 일관성을 실제로 어떻게 다루는지 조사한 연구.
  - Bailis 외, Feral [34] · Tang 외, Ad hoc transactions [36] — 앱이 DB 밖에서 직접 짠 동시성 제어의 실태. 아웃박스 릴레이도 이런 "직접 짠 동시성 제어"의 한 종류예요.
- **더 깊이 가려면**: Helland 2007을 1단계로 읽고, 노트 3절 결과를 그 글의 "불확실성 관리" 언어로 다시 써 보세요. 노트 10-4절의 "틈 길이 바꿔 보기"(유령 · 유실 비율이 틈 길이 ÷ 한 주문 시간을 따르는지)는 이 장치의 결과를 장치 밖으로 옮길 수 있는지 보는 좋은 연습이에요.
- **새 질문 여지 — 낮음~중간**: 패턴(아웃박스 · 멱등 키)은 잘 알려졌어요. 비어 보이는 곳은 **흔한 폴링 릴레이 구현이 워커를 늘릴 때 데드락 · 중복을 내는지**예요. 4절 Q6.
- **실현성**: 높음. MySQL 이미지가 이미 있고 노트의 `DeadlockLab`을 그대로 쓸 수 있어요. 다만 노트는 데드락 원인을 MySQL 오류 로그의 문장별 행 잠금 수와 앱의 "보낸 뒤" 횟수로 간접 확인했어요. 논문이라면 `performance_schema.data_locks`로 잠금 순서를 직접 보여야 해요.

---

## 4. 새 연구 질문 후보

"새롭다"는 판단은 이번 조사 범위(웹 검색 · 서지 확인) 안에서 내린 거예요. 시작 전에 2-2절 방법으로 한 번 더 찾아봐야 해요.

### Q1. Java 진영 부하 도구는 조정된 누락을 얼마나 일으키나 — 재현 가능한 비교

- **질문**: JMeter · Gatling · k6와 직접 만든 Java 부하기를 기본 설정과 열린 모델 설정으로 돌릴 때, 서버 멈춤 패턴별로 p99 · p99.9 오차가 얼마인가.
- **열려 있는 이유**: 이론은 Schroeder 외 [61], 문제 제기는 Tene [62], 정밀 도구는 Lancet [63] · Treadmill [64]이 있어요. Fruth 외 [66]는 Java 하네스의 꼬리 왜곡을 보였지만 DB 벤치마크(OLTPBench) 하나를 다뤘어요. 도구 간 비교는 비공식 저장소 [76] 정도이고 반복이 없어요.
- **최소 실험**: 서버가 정해진 시각표대로 멈추게 해서(예: 30초마다 1초, 무작위 0.2초) **정답 지연을 서버 쪽 로그로 알 수 있게** 해요. 도구 × 설정 × 멈춤 패턴마다 10회씩 돌리고, 정답 대비 백분위수 오차를 신뢰 구간과 함께 보고해요.
- **어느 쪽이든 흥미로운 결과**: 열린 모델 설정이 정답과 맞으면 "문제는 도구가 아니라 기본값"이라는 실무 지침이 나와요. 안 맞으면 도구의 구현 결함을 찾은 거예요.
- **위험**: 도구 설치(다운로드)가 필요해요. 4코어에서 부하기가 포화되면 열린 모델이 몰래 닫힌 모델로 바뀌어요. 새로움이 크지 않아서 연구 논문보다 **재현 · 경험 논문**(ICPE 산업 트랙, 워크숍)이 맞는 자리예요.

### Q2. 가상 스레드 + 커넥션 풀은 대기열 모델대로 움직이나

- **질문**: 가상 스레드를 켠 Spring Boot 앱에서 HikariCP 풀 대기 시간이 M/M/c(서버 c개짜리 대기열) 모델 예측과 얼마나 맞나. 플랫폼 스레드와 비교하면, 그리고 JDK 21(pinning 있음)과 24 이상(JEP 491)을 비교하면 어떤가.
- **열려 있는 이유**: 리틀의 법칙 [72] · 대기열 이론 교과서 [74]는 오래됐어요. 가상 스레드 측정은 예비 결과 수준의 학술 논문 [25]과 벤더 블로그 [26]가 대부분이에요. 모델 예측과 실측을 나란히 놓은 자료는 찾지 못했어요.
- **최소 실험**: PostgreSQL에 일 시간이 정해진 쿼리(예: `pg_sleep(0.01)`)를 두고, 풀 크기 c ∈ {5, 10, 20}, 열린 루프 도착률로 이용률 ρ를 0.3~0.95까지 올려요. Hikari 지표(대기 시간)와 Erlang-C 공식 예측을 비교해요. 각 점 5회 이상.
- **어느 쪽이든 흥미로운 결과**: 맞으면 "가상 스레드 시대의 풀 크기는 이 공식으로"라는 간단한 용량 산정법이 나와요. 안 맞으면 어긋나는 지점(pinning · 드라이버 락 · 스케줄러)을 찾는 것이 기여예요.
- **위험**: 앱 · DB · 부하기가 4코어를 나눠 쓰면 일 시간이 일정하지 않아요. OrbStack VM이 끼어 있어요. JDK 24 이상은 다운로드가 필요해요.

### Q3. 기본 설정의 지표 스택은 백분위수를 얼마나 틀리게 보고하나

- **질문**: Spring Boot + Micrometer의 기본 · 흔한 설정(서버 안 백분위수, 기본 SLO 칸, `percentiles-histogram`)과 Prometheus `histogram_quantile` 방식이 현실적인 지연 분포(이봉 · 꼬리 긴 분포)와 여러 인스턴스 합산에서 p99 · p99.9를 얼마나 틀리나.
- **열려 있는 이유**: DDSketch [69] · moments sketch [70] · t-digest [71]는 **알고리즘** 자체의 정확도를 평가해요. 칸 경계에 따른 오차는 Prometheus 문서 [77]가 경고하지만, "현장 기본값 조합의 오차를 분포 · 합산 패턴별로 정리한 표"는 찾지 못했어요.
- **최소 실험**: 노트 8절처럼 정답을 아는 합성 분포를 만들어 Micrometer에 기록하고, `histogram_quantile`의 선형 보간을 Java로 똑같이 구현해 오프라인으로 계산해요. Prometheus 설치 없이도 돼요. 분포 × 설정 × 인스턴스 수 × 시간 창마다 상대 오차를 재요.
- **어느 쪽이든 흥미로운 결과**: 오차가 작으면 "기본값으로 충분" 지침, 크면 "이 분포에서는 칸을 이렇게" 지침이 나와요.
- **위험**: 현업에서는 "알 만한 사람은 안다"로 여겨질 수 있어요. 새로움은 체계적 정량화와 지침에 있어요. **노트북 한 대로 가장 깨끗하게 할 수 있는 후보**예요(부하 · 잡음 영향 거의 없음).

### Q4. macOS 개발 환경 컨테이너 안의 fsync는 무엇을 약속하나

- **질문**: macOS 위 컨테이너 런타임별로 게스트의 fsync · FLUSH가 호스트에서 어떤 호출(fsync · F_BARRIERFSYNC · F_FULLFSYNC · 무시)이 되고, 그 결과 DB 커밋 지연 수치가 어떻게 달라지나.
- **열려 있는 이유**: 노트 11절의 추정이 출발점이에요. 가상화 계층의 flush 비용을 다룬 연구 [53]와 배리어 연구 [52]는 있지만, macOS 개발 환경 런타임을 비교한 자료는 찾지 못했어요. 2022년 Apple SSD flush 논쟁 [54]도 블로그 수준이에요.
- **최소 실험**: 런타임마다 같은 fsync 벤치마크와 `pg_test_fsync`를 돌리고, 호스트에서 `fs_usage`(sudo)로 실제 호출을 기록해요. 가능하면 별도 기기에서 전원 차단 실험(diskchecker 방식)을 해요.
- **어느 쪽이든 흥미로운 결과**: 런타임마다 다르면 "로컬 커밋 수치를 믿지 말라"에 근거가 생겨요. 같으면 그 자체로 개발자 문서의 빈칸을 메워요.
- **위험**: 런타임 설치가 필요해요. 버전이 바뀌면 결과가 금방 낡아요. 결론을 확정하려면 전원 차단 실험이 필요해요. 학술보다 **기술 보고서 · 워크숍(HotStorage류) · 블로그**가 맞는 자리예요.

### Q5. Spring · JPA 프로젝트의 "야생 동시성 제어"

- **질문**: 오픈소스 Spring Boot 프로젝트에서 노트 13절의 위험 패턴(`synchronized` + `@Transactional`, 잠금 없는 확인 후 갱신, `@Transactional` 자기 호출)이 얼마나 흔하고, 실제로 재현되는 버그는 몇 개인가.
- **열려 있는 이유**: Feral [34]은 Rails, ACIDRain [35]은 PHP 쇼핑몰, Ad hoc transactions [36]은 웹 앱 8개를 다뤘어요. Spring 고유의 프록시 문제(자기 호출 · 락과 커밋 순서)는 이 연구들의 분류 밖에 있어요. 다만 [36]의 대상 앱 목록은 아직 확인하지 못했어요.
- **최소 실험**: 별 수 기준으로 Spring Boot 저장소 N개를 골라 패턴을 찾고(grep → 수작업 확인), 표본 몇 개를 노트의 재고 실험 하네스로 재현해요.
- **어느 쪽이든 흥미로운 결과**: 흔하면 정적 검사 규칙을 제안할 근거가 생기고, 드물면 "Spring의 관례가 이 문제를 막아 준다"는 것도 결과예요.
- **위험**: 수작업이 많아요. 찾은 버그는 공개 전에 해당 프로젝트에 먼저 알리는 것이 예의예요. 소프트웨어 공학 학회(ICSE · FSE 계열) 쪽 방법론(표본 추출 · 평가자 간 일치도)을 따로 공부해야 해요.

### Q6. 오픈소스 아웃박스 릴레이는 워커를 늘릴 때 데드락 · 중복을 내나 (덧붙임)

- **질문**: 공개된 아웃박스 라이브러리와 예제가 쓰는 잠금 방식(`FOR UPDATE` · `SKIP LOCKED` · 낙관적 갱신 · 리더 하나)과 인덱스 조합에서, 워커를 1 → 8로 늘리면 MySQL · PostgreSQL에서 데드락과 중복 발송이 얼마나 나나.
- **열려 있는 이유**: 아웃박스는 패턴 문서 [84]와 책 [81] 수준으로 정리돼 있어요. Feral [34] · Ad hoc transactions [36]는 앱이 직접 짠 동시성 제어를 조사했지만, 이번 조사 범위 안에서는 메시지 릴레이를 따로 다룬 자료를 찾지 못했어요. 노트 4-4절에서 `(status, id)` 인덱스 + `FOR UPDATE` 조합이 데드락 → 중복으로 이어지는 것을 봤는데, 같은 조합이 실제 구현에 얼마나 있는지는 아직 몰라요.
- **최소 실험**: 구현 N개를 골라 잠금 방식 · 인덱스 · "보낸 뒤 커밋" 순서를 표로 정리해요(코드 읽기). 대표 조합 몇 개를 `DeadlockLab` 하네스로 옮겨 워커 수 × DB × 인덱스 유무마다 5회 이상 돌리고, 데드락 수와 중복 수를 신뢰 구간과 함께 보고해요.
- **어느 쪽이든 흥미로운 결과**: 흔하면 "릴레이는 `SKIP LOCKED`나 리더 하나로, 상태 인덱스는 이렇게"라는 지침과 해당 프로젝트에 보낼 이슈가 나와요. 드물면 "실제 구현은 이미 이 문제를 피한다"는 것이 결과예요.
- **위험**: Q5처럼 표본 고르기와 코드 읽기 수작업이 많아요. PostgreSQL은 잠금 구현이 달라 같은 데드락이 안 날 수 있어요(노트 10-4절, 아직 안 잼). 라이브러리를 받으려면 다운로드 승인이 필요해요. 작은 경험 보고서 · 기술 블로그가 맞는 자리예요.

---

## 5. 추천

### 1순위 — Q1(조정된 누락 재현 비교), 첫걸음은 논문 한 편 재현

이유는 세 가지예요. 가장 최근에 쓴 latency 노트의 실험 코드를 그대로 쓸 수 있어요. **정답을 알 수 있는 실험**이라 결과 해석이 깔끔해요. 그리고 선행 연구 [61] [63] [64] [66]의 위치가 분명해서 "무엇이 새로운가"를 쓰기 쉬워요.

첫걸음은 작게 잡아요.

1. Keshav의 글 [1]을 읽어요(두 쪽).
2. Schroeder 외 NSDI 2006 [61]을 1단계 → 2단계로 읽어요. 열린 · 닫힌 모델의 평균 응답 시간을 비교한 그래프 하나를 골라요.
3. 노트의 가짜 서버로 그 그래프를 다시 그려요. 각 점 5회 반복, 중앙값과 범위를 함께 그려요.
4. 결과를 1-2절 구조(초록 · 기여 · 방법 · 평가 · 한계)로 4~6쪽짜리 "재현 노트"로 써요. 레포의 `docs/notes/` 아래에 두면 돼요.

이게 잘 되면 도구 비교(Q1 본편)로 넓혀요. 도구 설치는 그때 승인을 받아요.

### 2순위 — Q2(가상 스레드 + 커넥션 풀 대 대기열 모델)

현업 가치가 가장 커요. thread-model · resilience · latency · transactions 노트가 한곳에서 만나요. 다만 잡음이 크고 변수가 많아서 1순위로 측정 습관을 다진 뒤에 하는 것이 좋아요.
더 작게 몸을 풀고 싶다면 **Q3**가 대안이에요. 부하 없이 노트북에서 깨끗하게 끝낼 수 있어요.
**Q6**는 Q5의 작은 판이에요. 이미 있는 하네스로 시작할 수 있어서, Q5에 들어가기 전에 "코드를 읽고 표로 정리한 뒤 재현하는" 방법을 익히기 좋아요.

### 기대치에 대해 솔직하게

- **시간**: 워크숍 수준의 측정 논문 한 편도 퇴근 후 시간으로는 보통 몇 달이 걸려요. 실험보다 문헌 조사와 글쓰기가 더 오래 걸리는 경우가 많아요.
- **새로움의 기준**: 심사자는 "그래서 무엇을 새로 알게 됐나"를 물어요. "내 맥에서 재 봤다"는 새로움이 아니에요. "기존 연구가 다루지 않은 조건 X에서 Y가 Z만큼 다르다, 그리고 그 이유는 W다"가 새로움이에요.
- **탈락은 기본값이에요**: 상위 학회 채택률은 20% 안팎인 경우가 많고, 좋은 논문도 여러 번 떨어진 뒤에 붙어요.
- **가장 현실적인 결과**: 재현 노트 → 탄탄한 기술 블로그 · arXiv 기술 보고서 → 저자 · 연구자와 대화 → (운이 좋으면) 워크숍 논문이에요. 중간 단계에서 멈춰도 그 과정 자체가 현업 실력으로 남아요. 이 레포의 노트가 이미 그 길의 첫 구간이에요.

---

## 6. 참고 문헌

[확인함]은 이번 작업에서 웹 검색 · 원문 페이지로 제목 · 저자 · 학회 · 연도가 맞는지 확인한 항목이에요. [미확인]은 확인하지 못했거나 일부만 확인한 항목이에요.
번호 범위: 1–19 방법론 · 제도, 20–26 스레드, 27–36 트랜잭션, 37–40 쿼리 튜닝, 41–44 1BRC · JVM, 45–47 JPA, 48–54 내구성, 55–59 장애 전파, 60–77 지연 · 대기열.

1. S. Keshav, "How to Read a Paper", ACM SIGCOMM CCR 37(3):83–84, 2007. https://www.cs.princeton.edu/courses/archive/fall10/cos597B/papers/howtoread-keshav.pdf [확인함]
2. arXiv, "The arXiv endorsement system". https://info.arxiv.org/help/endorsement.html [확인함] (2026-01 갱신 세부는 미확인)
3. ACM, "Artifact Review and Badging" (현행 v1.1, 아래 페이지에서 링크). https://www.acm.org/publications/policies/artifact-review-badging/ [확인함]
4. A. Georges, D. Buytaert, L. Eeckhout, "Statistically Rigorous Java Performance Evaluation", OOPSLA 2007, pp. 57–76. doi:10.1145/1297027.1297033 [확인함]
5. T. Kalibera, R. Jones, "Rigorous Benchmarking in Reasonable Time", ISMM 2013, pp. 63–74. doi:10.1145/2464157.2464160 [확인함]
6. T. Mytkowicz, A. Diwan, M. Hauswirth, P. F. Sweeney, "Producing Wrong Data Without Doing Anything Obviously Wrong!", ASPLOS 2009, pp. 265–276. doi:10.1145/1508244.1508275 [확인함]
7. T. Hoefler, R. Belli, "Scientific Benchmarking of Parallel Computing Systems", SC 2015, 73:1–73:12. doi:10.1145/2807591.2807644 [확인함]
8. E. van der Kouwe, G. Heiser, D. Andriesse, H. Bos, C. Giuffrida, "SoK: Benchmarking Flaws in Systems Security", IEEE EuroS&P 2019, pp. 310–325. doi:10.1109/EuroSP.2019.00031 [확인함]
9. E. Barrett, C. F. Bolz-Tereick, R. Killick, S. Mount, L. Tratt, "Virtual Machine Warmup Blows Hot and Cold", OOPSLA 2017 (PACMPL 1, 52). doi:10.1145/3133876 [확인함]
10. L. Traini, V. Cortellessa, D. Di Pompeo, M. Tucci, "Towards Effective Assessment of Steady State Performance in Java Software: Are We There Yet?", Empirical Software Engineering 28, 13, 2023. arXiv:2209.15369 [확인함]
11. C. Laaber, J. Scheuner, P. Leitner, "Software Microbenchmarking in the Cloud. How Bad Is It Really?", Empirical Software Engineering 24(4), 2019. doi:10.1007/s10664-019-09681-1 [확인함]
12. L. Bulej, V. Horký, P. Tůma, F. Farquet, A. Prokopec, "Duet Benchmarking: Improving Measurement Accuracy in the Cloud", ICPE 2020, pp. 100–107. doi:10.1145/3358960.3379132 [확인함]
13. C. Collberg, T. A. Proebsting, "Repeatability in Computer Systems Research", CACM 59(3):62–69, 2016. doi:10.1145/2812803 [확인함]
14. S. M. Blackburn 외, "Rethinking Java Performance Analysis", ASPLOS 2025. doi:10.1145/3669940.3707217 [확인함]
15. USENIX, "USENIX ATC announcement" (2025-05). https://www.usenix.org/blog/usenix-atc-announcement [확인함] (ACM SIGOPS 승계는 2차 자료로만 확인)
16. ICPE 2026, Industry Track. https://icpe2026.spec.org/tracks-and-submissions/industry-track/ [확인함]
17. "Systematizing Systematization of Knowledge" (SoK 논문 모음). https://oaklandsok.github.io/ [확인함]
18. 한국정보과학회, 정보과학회 컴퓨팅의 실제 논문지 (KIISE Transactions on Computing Practices). https://koreascience.kr/journal/JBGHLZ.pub [확인함]
19. 한국정보과학회(KIISE) KCC · KSC. https://www.kiise.or.kr [미확인] (KCC 2026 · KSC 2025 개최는 참가 연구실 게시물 등 2차 자료로 확인, 학회 공식 페이지는 열어 보지 못함)
20. M. Welsh, D. Culler, E. Brewer, "SEDA: An Architecture for Well-Conditioned, Scalable Internet Services", SOSP 2001. [확인함]
21. R. von Behren, J. Condit, E. Brewer, "Why Events Are a Bad Idea (for High-concurrency Servers)", HotOS IX, 2003. https://www.usenix.org/conference/hotos-ix/why-events-are-bad-idea-high-concurrency-servers [확인함]
22. OpenJDK, JEP 444: Virtual Threads (JDK 21). https://openjdk.org/jeps/444 [확인함]
23. OpenJDK, JEP 491: Synchronize Virtual Threads without Pinning (JDK 24). https://openjdk.org/jeps/491 [확인함]
24. D. Beronić, P. Pufek, B. Mihaljević, A. Radovan, "On Analyzing Virtual Threads – a Structured Concurrency Model for Scalable Applications on the JVM", MIPRO 2021, pp. 1939–1944. doi:10.23919/MIPRO52101.2021.9596855 [확인함]
25. L. Lasić, D. Beronić, "Assessing the Efficiency of Java Virtual Threads in Database-Driven Server Applications", MIPRO 2024. doi:10.1109/MIPRO60963.2024.10569754 [확인함] (본문 미열람)
26. MariaDB, "Benchmark JDBC connectors and Java 21 virtual threads" (블로그). https://mariadb.com/resources/blog/benchmark-jdbc-connectors-and-java-21-virtual-threads/ [확인함]
27. H. Berenson, P. Bernstein, J. Gray, J. Melton, E. O'Neil, P. O'Neil, "A Critique of ANSI SQL Isolation Levels", SIGMOD 1995, pp. 1–10. doi:10.1145/223784.223785 [확인함]
28. A. Adya, "Weak Consistency: A Generalized Theory and Optimistic Implementations for Distributed Transactions", MIT 박사 논문, 1999 (MIT-LCS-TR-786). https://dspace.mit.edu/handle/1721.1/149899 [확인함]
29. M. Kleppmann, Hermitage (2014). https://github.com/ept/hermitage [확인함]
30. K. Kingsbury, P. Alvaro, "Elle: Inferring Isolation Anomalies from Experimental Observations", PVLDB 14(3):268–280. doi:10.14778/3430915.3430918 [확인함] (연도는 2020 · 2021로 표기가 갈림)
31. P. Alvaro, K. Kingsbury, "Jepsen: MySQL 8.0.34" (2023-12). https://jepsen.io/analyses/mysql-8.0.34 [확인함]
32. M. J. Cahill, U. Röhm, A. D. Fekete, "Serializable Isolation for Snapshot Databases", SIGMOD 2008. [확인함]
33. D. R. K. Ports, K. Grittner, "Serializable Snapshot Isolation in PostgreSQL", PVLDB 5(12):1850–1861, 2012. arXiv:1208.4179 [확인함]
34. P. Bailis, A. Fekete, M. J. Franklin, A. Ghodsi, J. M. Hellerstein, I. Stoica, "Feral Concurrency Control", SIGMOD 2015, pp. 1327–1342. doi:10.1145/2723372.2737784 [확인함]
35. T. Warszawski, P. Bailis, "ACIDRain: Concurrency-Related Attacks on Database-Backed Web Applications", SIGMOD 2017. doi:10.1145/3035918.3064037 [확인함]
36. C. Tang 외, "Ad Hoc Transactions in Web Applications: The Good, the Bad, and the Ugly", SIGMOD 2022. doi:10.1145/3514221.3526120 [확인함]
37. P. G. Selinger 외, "Access Path Selection in a Relational Database Management System", SIGMOD 1979, pp. 23–34. doi:10.1145/582095.582099 [확인함]
38. V. Leis, A. Gubichev, A. Mirchev, P. Boncz, A. Kemper, T. Neumann, "How Good Are Query Optimizers, Really?", PVLDB 9(3):204–215, 2015. [확인함]
39. G. Graefe, "Modern B-Tree Techniques", Foundations and Trends in Databases 3(4), 2011. [확인함] (책 안의 권장 인용은 2010)
40. D. Van Aken, A. Pavlo, G. J. Gordon, B. Zhang, "Automatic Database Management System Tuning Through Large-scale Machine Learning", SIGMOD 2017. doi:10.1145/3035918.3064029 [확인함]
41. G. Morling, "1BRC — The Results Are In!" (2024). https://morling.dev/blog/1brc-results-are-in [확인함]
42. A. Crotty, V. Leis, A. Pavlo, "Are You Sure You Want to Use MMAP in Your Database Management System?", CIDR 2022. https://db.cs.cmu.edu/mmap-cidr2022/ [확인함]
43. G. Langdale, D. Lemire, "Parsing Gigabytes of JSON per Second", The VLDB Journal 28(6), 2019. doi:10.1007/s00778-019-00578-5 [확인함]
44. C. Wimmer 외, "Initialize Once, Start Fast: Application Initialization at Build Time", OOPSLA 2019 (PACMPL 3, 184). doi:10.1145/3360610 [확인함]
45. T.-H. Chen, W. Shang, Z. M. Jiang, A. E. Hassan, M. Nasser, P. Flora, "Detecting Performance Anti-patterns for Applications Developed Using Object-Relational Mapping", ICSE 2014, pp. 1001–1012. doi:10.1145/2568225.2568259 [확인함]
46. J. Yang, C. Yan, P. Subramaniam, S. Lu, A. Cheung, "How Not to Structure Your Database-Backed Web Applications: A Study of Performance Bugs in the Wild", ICSE 2018, pp. 800–810. doi:10.1145/3180155.3180194 [확인함]
47. A. Cheung, S. Madden, A. Solar-Lezama, "Sloth: Being Lazy Is a Virtue (When Issuing Database Queries)", SIGMOD 2014, pp. 931–942. doi:10.1145/2588555.2593672 [확인함]
48. T. S. Pillai 외, "All File Systems Are Not Created Equal: On the Complexity of Crafting Crash-Consistent Applications", OSDI 2014, pp. 433–448. [확인함]
49. M. Zheng, J. Tucek, F. Qin, M. Lillibridge, "Understanding the Robustness of SSDs under Power Fault", FAST 2013, pp. 271–284. [확인함]
50. M. Zheng 외, "Torturing Databases for Fun and Profit", OSDI 2014, pp. 449–464. [확인함]
51. A. Rebello, Y. Patel, R. Alagappan, A. C. Arpaci-Dusseau, R. H. Arpaci-Dusseau, "Can Applications Recover from fsync Failures?", USENIX ATC 2020, pp. 753–767. [확인함]
52. Y. Won 외, "Barrier-Enabled IO Stack for Flash Storage", FAST 2018, pp. 211–226. https://www.usenix.org/conference/fast18/presentation/won [확인함]
53. M. Saxena, P. Zhou, D. A. Pease, "vDrive: An Efficient and Consistent Virtual I/O System", TRIOS 2015(추정). [미확인] (저자 · 제목은 PDF 검색 결과로 봤고, 학회 · 연도는 파일 이름에서 추정)
54. M. Tsai, "Apple SSD Benchmarks and F_FULLFSYNC" (2022, 블로그). https://mjtsai.com/blog/2022/02/17/apple-ssd-benchmarks-and-f_fullsync [미확인] (durability 노트에서 인용, 이번에 다시 열지 않음)
55. N. Bronson, A. Aghayev, A. Charapko, T. Zhu, "Metastable Failures in Distributed Systems", HotOS 2021. [확인함]
56. L. Huang 외, "Metastable Failures in the Wild", OSDI 2022. https://www.usenix.org/conference/osdi22/presentation/huang-lexiang [확인함]
57. H. S. Gunawi 외, "Why Does the Cloud Stop Computing? Lessons from Hundreds of Service Outages", SoCC 2016. doi:10.1145/2987550.2987583 [확인함]
58. T. Dai, J. He, X. Gu, S. Lu, "Understanding Real-World Timeout Problems in Cloud Server Systems", IEEE IC2E 2018. [확인함] (쪽수 · DOI는 미확인)
59. B. Stoica 외, "If At First You Don't Succeed, Try, Try, Again…? Insights and LLM-informed Tooling for Detecting Retry Bugs in Software Systems", SOSP 2024. doi:10.1145/3694715.3695971 [확인함]
60. J. Dean, L. A. Barroso, "The Tail at Scale", CACM 56(2):74–80, 2013. doi:10.1145/2408776.2408794 [확인함]
61. B. Schroeder, A. Wierman, M. Harchol-Balter, "Open Versus Closed: A Cautionary Tale", NSDI 2006, pp. 239–252. [확인함]
62. G. Tene, "How NOT to Measure Latency" (강연, 2015). https://www.infoq.com/presentations/latency-pitfalls/ [확인함] (QCon SF 2015 기록은 확인, Strange Loop 2015 발표는 2차 자료로만 확인)
63. M. Kogias, S. Mallon, E. Bugnion, "Lancet: A Self-correcting Latency Measuring Tool", USENIX ATC 2019, pp. 881–896. [확인함]
64. Y. Zhang, D. Meisner, J. Mars, L. Tang, "Treadmill: Attributing the Source of Tail Latency through Precise Load Testing and Statistical Inference", ISCA 2016, pp. 456–468. [확인함]
65. J. Li, N. K. Sharma, D. R. K. Ports, S. D. Gribble, "Tales of the Tail: Hardware, OS, and Application-level Sources of Tail Latency", SoCC 2014. doi:10.1145/2670979.2670988 [확인함]
66. M. Fruth, S. Scherzinger, W. Mauerer, R. Ramsauer, "Tell-Tale Tail Latencies: Pitfalls and Perils in Database Benchmarking", TPCTC 2021 (LNCS 13169). arXiv:2107.11607 [확인함]
67. A. Vulimiri, P. B. Godfrey, R. Mittal, J. Sherry, S. Ratnasamy, S. Shenker, "Low Latency via Redundancy", CoNEXT 2013, pp. 283–294. [확인함]
68. M. Primorac, K. Argyraki, E. Bugnion, "When to Hedge in Interactive Services", NSDI 2021, pp. 373–387. [확인함]
69. C. Masson, J. E. Rim, H. K. Lee, "DDSketch: A Fast and Fully-Mergeable Quantile Sketch with Relative-Error Guarantees", PVLDB 12(12):2195–2205, 2019. doi:10.14778/3352063.3352135 [확인함]
70. E. Gan, J. Ding, K. S. Tai, V. Sharan, P. Bailis, "Moment-Based Quantile Sketches for Efficient High Cardinality Aggregation Queries", PVLDB 11(11):1647–1660, 2018. [확인함]
71. T. Dunning, O. Ertl, "Computing Extremely Accurate Quantiles Using t-Digests", arXiv:1902.04023, 2019. [확인함]
72. J. D. C. Little, "A Proof for the Queuing Formula: L = λW", Operations Research 9(3):383–387, 1961. doi:10.1287/opre.9.3.383 [확인함]
73. J. F. C. Kingman, "The Single Server Queue in Heavy Traffic", Proc. Cambridge Phil. Soc. 57(4):902–904, 1961. doi:10.1017/S0305004100036094 [확인함]
74. M. Harchol-Balter, Performance Modeling and Design of Computer Systems: Queueing Theory in Action, Cambridge University Press, 2013. [확인함]
75. M. Mitzenmacher, "The Power of Two Choices in Randomized Load Balancing", IEEE TPDS 12(10):1094–1104, 2001. [확인함]
76. Kurtis-H, load-tool-showdown (GitHub, 2026). https://github.com/Kurtis-H/load-tool-showdown [확인함] (존재와 개요만, 피어 리뷰 아님)
77. Prometheus, "Histograms and summaries". https://prometheus.io/docs/practices/histograms/ [미확인] (latency 노트에서 인용, 이번에 다시 열지 않음)
78. P. Helland, "Life beyond Distributed Transactions: an Apostate's Opinion", CIDR 2007. https://ics.uci.edu/~cs223/papers/cidr07p15.pdf [미확인] (dual-write 노트 9절에서 인용, 이번에 다시 열지 않음)
79. P. Helland, "Idempotence Is Not a Medical Condition", ACM Queue 10(4), 2012. https://queue.acm.org/detail.cfm?id=2187821 [미확인] (같음)
80. J. H. Saltzer, D. P. Reed, D. D. Clark, "End-to-End Arguments in System Design", ACM TOCS 2(4), 1984. [미확인] (같음)
81. M. Kleppmann, Designing Data-Intensive Applications, O'Reilly, 2017. [미확인] (같음)
82. H. Garcia-Molina, K. Salem, "Sagas", SIGMOD 1987. [미확인]
83. R. Laigner 외, "Data Management in Microservices: State of the Practice, Challenges, and Research Directions", PVLDB 14(13), 2021. [미확인]
84. C. Richardson, "Pattern: Transactional outbox". https://microservices.io/patterns/data/transactional-outbox.html [미확인] (dual-write 노트 9절에서 인용)
