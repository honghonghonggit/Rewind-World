# 실행과 시험

명령은 Windows 명령 프롬프트 기준이다. 다른 운영체제에서는 폴더 표시만 바꾸면 된다.

## 필요한 것
- Java 21 이상
- Maven 3.9 이상
- Node.js 22 이상(화면을 만들 때만)
- 실험 문서를 만들 때 Python 3.11 이상

메모리는 서버 다섯 개를 합쳐 1~2GB 정도 쓴다.

## 실행
```
cd C:\포트폴리오\Rewind-World\web
npm ci
npm run build
cd C:\포트폴리오\Rewind-World\server
mvn package
java -jar target\rewind-world.jar
```
브라우저에서 http://localhost:8080 을 연다. 서버 프로세스 다섯 개는 자동으로 뜨고, Ctrl+C를 누르면 모두 꺼진다.
세계는 `server\.run` 폴더에 저장된다. 다시 실행하면 이어지고, 새 세계를 원하면 이 폴더를 지운다. 기록 형식이 바뀌면 안쪽의 다른 폴더에 새로 시작하므로 옛 기록은 읽지 않는다.

| 선택 | 뜻 | 기본값 |
|---|---|---|
| `port=8080` | 화면 주소의 포트 | 8080 |
| `base=7100` | 서버끼리 쓰는 첫 포트 | 7100 |
| `servers=5` | 서버 수(새 세계에만 적용) | 5 |
| `heap=500` | 서버 하나가 쓸 수 있는 메모리(MB) | 500 |
| `dir=.run` | 저장 폴더 | .run |

## Docker로 실행
```
cd C:\포트폴리오\Rewind-World
docker build -t rewind-world .
docker run --rm -p 8080:8080 rewind-world
```

## GitHub Codespaces로 실행
레포 화면의 Code > Codespaces > Create codespace on main을 누른다. 준비가 끝나면 아래를 실행하고, 뜨는 알림에서 브라우저로 연다.
```
java -jar server/target/rewind-world.jar
```

## 화면을 고치면서 보기
위의 서버를 켜 둔 채 다른 창에서 실행한다.
```
cd C:\포트폴리오\Rewind-World\web
npm run dev
```

## 시험
```
cd C:\포트폴리오\Rewind-World\server
mvn test
```
가상 시계 시험을 원하는 만큼 돌리려면 시작 시드와 판 수를 준다. 실패하면 시드가 나오고, 같은 시드는 같은 장애를 다시 만든다.
```
cd C:\포트폴리오\Rewind-World\server
java -cp target\rewind-world.jar dev.rewind.sim.Trial 1 1000
java -Dwhy=1 -cp target\rewind-world.jar dev.rewind.sim.Trial 153 1
```
안전장치를 끄고 돌리려면 장애 세기와 끌 것(majority, sync, fold, resync, inflight, doubt, early)을 덧붙인다.
```
java -cp target\rewind-world.jar dev.rewind.sim.Trial 1 1000 1 sync
```

## 실험
시간을 재므로 다른 작업 없이 혼자 돌린다. 4코어에서 약 40분, 메모리는 8GB 이상 남아 있어야 한다.
```
cd C:\포트폴리오\Rewind-World
python scripts\experiments.py
python scripts\make-results-doc.py
```
