# CLAUDE.md

「처음부터 제대로 배우는 스프링부트」 실습 레포이자, 1년 차 개발자의 학습 노트(`docs/`) 저장소다. 설명은 한국어로 쓴다.

## 학습 자료(`docs/`)를 만들거나 고치기 전에

**먼저 [docs/LEARNING-DESIGN.md](docs/LEARNING-DESIGN.md)를 읽는다.** 요약하면 이렇다.

- 병목은 문서의 질이 아니라 **학습자가 소화하는 속도**다. 새 노트를 더 만들기보다 지금 공부하는 노트 하나를 끝내게 돕는다.
- 노트의 공부 시작점은 `study.md`(1년 차 학습판)다. 예측 → 실행 → 답 펼치기, 직접 쳐 보는 연습 공간, "할 수 있다" 체크리스트, "지금은 건너뛰어도 되는 것"으로 구성한다. 예시는 [docs/notes/transactions/study.md](docs/notes/transactions/study.md)다.
- `study.md`와 연습 공간은 **학습자가 그 노트를 시작할 때만** 만든다. 미리 모든 노트에 만들지 않는다.
- 설명을 늘리기 전에 **해 볼 거리로 바꿀 수 있는지**부터 본다.
- 연습 공간(`src/practice/`, `./gradlew practiceTest`)을 만들면 세 가지를 확인한다. 정답을 채우면 전부 초록인지, 빈칸으로 되돌렸는지, 버그 코드가 우연히 통과하지 않는지.
- 문서의 숫자와 출력은 추측하지 않고 실제로 돌려 얻은 값을 쓴다.
- 노트를 고치면 `python3 docs/tools/notecheck.py --base origin/main`이 통과해야 한다. 링크 · 개인 맥락 낱말 · visual 레이아웃 · 코드 블록과 소스의 일치는 전체를, 새 "잠금" · 80칸 넘는 코드 줄 · 밀린 소스 줄 번호 인용은 바뀐 것만 본다. 소스를 줄여 옮긴 코드 블록은 첫 줄 주석에 "줄임" · "일부" 같은 말을 적는다(목록은 스크립트 머리 주석). CI(`docs` 워크플로)도 같은 것을 돌린다.

## 책 실습 코드

- 책을 따라 쓰는 코드는 별도 프로젝트 `book-practice/`에 있다. **학습자가 직접 치는 곳이다.** 요청이 없으면 Claude가 코드를 대신 쓰지 않는다. 막힌 곳을 같이 보거나 설명하는 건 괜찮다.
- 레포 루트 프로젝트(Gradle 이름 `demo`)의 `coffee` · `product` 패키지는 노트(Spring 기초 노트의 런북 출력, `notes/lifecycle`, 배포 노트의 `StartupLab`)가 기대고 있다. 책 진도에 맞춰 바꾸지 않는다.

## 빌드

- Gradle은 JAVA_HOME 17로 돌리고, 컴파일은 toolchain 21로 한다.
- 포트 8080은 사용자가 쓰는 포트다. 실험용 서버는 다른 포트를 쓴다.
- 기본 `./gradlew test`에는 연습 공간(`practice` 소스 세트)이 들어가지 않는다.
- Java 포맷은 Spotless + Palantir(`gradle/format.gradle`, 루트와 `book-practice` 공용)이다. 컴파일 전에 자동 적용되고, CI(`format` 워크플로)는 `spotlessCheck`만 한다. 노트에 소스 줄 번호(스택 트레이스 · `grep -n` 출력)를 적을 때는 포맷된 뒤의 값을 실제로 돌려 얻는다.
