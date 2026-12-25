# Rewind-World 작업 규칙

작업 전에 docs/DESIGN.md를 먼저 읽는다. 설계가 바뀌면 해당 절을 고친다.

- 한국어로 답한다. 요청한 범위만 하고 수정은 최소로 한다.
- 브랜치를 만들지 않고 main에서 바로 작업하고 커밋한다. 커밋에 Claude를 공동 작성자로 남기지 않는다. 레포에 실명을 넣지 않는다.
- "최초"라고 쓰지 않는다. 필요한 부분만 다시 계산하는 연구는 앞서 있다(DESIGN.md 3절).
- 수치는 scripts/make-results-doc.py가 results/에서 만든다. docs/RESULTS.md와 README의 표시된 부분은 손으로 고치지 않는다.
- 비교 실험은 모든 방식에 같은 시드와 수정, 장애를 쓰고 다른 작업 없이 혼자 돌린다.
- world/Rules.java는 순수한 함수로 둔다. 읽기 2칸, 쓰기 자기 칸, 내보내기 1틱 이상 뒤라는 약속을 깨면 결과가 틀린다.
- node/, raft/, region/에서는 시계, 난수, 스레드, 소켓을 직접 쓰지 않는다. 가상 시계 시험이 이것에 기댄다.
- 확정(Settle), 의심, 굳히기, Raft를 고치면 이유 주석과 docs/CODE_GUIDE.md를 고치고 sim.Trial을 1,000판 이상 돌린다.
- 화면과 서버의 통신 형식을 바꾸면 View.java, Gate.java와 web/src/net.ts, world.ts, story.ts를 함께 고친다.
- 실행 명령은 docs/RUN.md에 있다.
