"""results/*.csv로 docs/RESULTS.md, 그림, README의 표시된 부분을 만든다. 수치를 손으로 옮기지 않기 위한 것이다."""
import csv, math, pathlib, re, statistics as st
from collections import OrderedDict

ROOT = pathlib.Path(__file__).resolve().parent.parent
NAME = OrderedDict(scratch="처음부터 전부", snapshot="고친 날 저장본부터 전부", plain="고친 날 저장본부터 전부(이력 안 남김)", ours="영향받은 사건만(이 방식)")
OFF = dict(majority="과반이 아니라 한 대만 써도 확정", sync="디스크에 쓰기 전에 답함", fold="그림을 나눠 주기 전에 과거를 버림",
           resync="빠진 소식이 있어도 그냥 이어 감", inflight="오는 중인 소식을 세지 않고 확정", doubt="서버를 갈아탄 뒤의 의심을 퍼뜨리지 않음", early="아직 모르는 수정의 영향을 미리 받아들임")


def rows(name):
    with open(ROOT / "results" / name, encoding="utf-8") as f:
        return list(csv.DictReader(f))


def n(v):
    return f"{int(v):,}"


def ms(v):
    return f"{v / 1000:.2f}초" if v >= 1000 else f"{v:.0f}ms" if v >= 10 else f"{v:.1f}ms"


def pct(list_, q):
    a = sorted(list_)
    return a[min(len(a) - 1, math.ceil(q * len(a)) - 1)]


def table(head, body):
    return "\n".join(["| " + " | ".join(head) + " |", "|" + "---|" * len(head)] + ["| " + " | ".join(r) + " |" for r in body])


# ---------- 읽기 ----------
redo = rows("redo-256.csv") + rows("redo-512.csv")
trials, storm = rows("trials.csv"), rows("storm.csv")
seek = rows("seek.csv")
WISH = ["이 집이 없었다면", "여기에 집이 있었다면", "주민이 더 많았다면", "둘레에 나무가 더 많았다면"]
WAY = OrderedDict(plain="아무 데나 골라 전부 다시 돌림", follow="아무 데나 골라 달라진 것만", back="거슬러 올라가 골라 달라진 것만", ours="이 방식")
AGES = sorted({float(r["age_days"]) for r in redo if r["age_days"]})


def cell(world, age, method, key):
    return [float(r[key]) for r in redo if r["world"] == str(world) and r["method"] == method and (method == "scratch" or float(r["age_days"]) == age)]


def redo_table(world):
    body = []
    for a in AGES:
        ours, plain, snap = (cell(world, a, m, "ms") for m in ("ours", "plain", "snapshot"))
        share = [100 * o / s for o, s in zip(cell(world, a, "ours", "events"), cell(world, a, "snapshot", "events"))]
        body.append([f"{a:g}일 전", ms(st.median(ours)), ms(max(ours)), ms(st.median(plain)), ms(st.median(snap)), ms(st.median(cell(world, a, "scratch", "ms"))), f"{st.median(share):.2f}%", f"{max(share):.2f}%"])
    return table(["고친 때", "이 방식(중앙값)", "이 방식(최악)", "저장본부터, 이력 안 남김", "저장본부터", "처음부터", "다시 실행한 사건 비율(중앙값)", "비율(최악)"], body)


def tries(method, wish=None):
    return [r for r in seek if r["method"] == method and (wish is None or int(r["wish"]) == wish)]


def hit(q):
    return sum(r["best"] != "" for r in q)


def seek_table():
    body = []
    for m, name in WAY.items():
        q = tries(m)
        body.append([name] + [f"{hit(tries(m, w))} / {len(tries(m, w))}" for w in range(4)] + [f"**{hit(q)} / {len(q)}**", n(st.median(int(r["tried"]) for r in q))])
    return table(["방식", *WISH, "모두", "3초에 본 후보(중앙값)"], body)


def gain_table():
    body = []
    for m, name in WAY.items():
        g = [st.mean(int(r["best"] or r["before"]) - int(r["before"]) for r in tries(m, w)) for w in (2, 3)]
        c = [int(r["changed"]) for r in tries(m) if r["changed"]]
        body.append([name, f"+{g[0]:.1f}명", f"+{g[1]:.1f}그루", f"{n(st.median(c))}칸" if c else "-"])
    return table(["방식", "늘어난 주민(평균, 못 찾으면 0)", "늘어난 나무(평균, 못 찾으면 0)", "답이 바꾼 칸(중앙값)"], body)


def chart():
    """세계 크기별 작은 그래프 두 개. 세로는 로그 눈금"""
    W, H, L, T, PW, PH = 1080, 448, 84, 112, 390, 250
    top, low = 4, -2
    y = lambda v: T + PH * (top - math.log10(max(v, 0.01))) / (top - low)
    col = dict(ours="#d4532b", snapshot="#4b5563", plain="#8a919c")
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" font-family="Pretendard,\'Apple SD Gothic Neo\',\'Malgun Gothic\',sans-serif" role="img" aria-label="과거를 고쳤을 때 다시 계산하는 시간">',
         f'<rect width="{W}" height="{H}" rx="16" fill="#fffaf0"/>', '<text x="28" y="42" font-size="21" font-weight="800" fill="#2b2a33">과거를 하나 고친 뒤 지금을 다시 만드는 시간</text><text x="28" y="68" font-size="15" fill="#6f6a63">중앙값입니다. 눈금 한 칸이 10배라서, 두 칸 아래면 100배 빠릅니다</text>']
    for k, world in enumerate((256, 512)):
        x0 = L + k * (PW + 116)
        x = lambda i: x0 + 18 + i * (PW - 36) / (len(AGES) - 1)
        o.append(f'<text x="{x0}" y="{T - 14}" font-size="16" font-weight="700" fill="#2b2a33">{world}×{world}칸 세계</text>')
        for e in range(low, top + 1):
            o.append(f'<line x1="{x0}" x2="{x0 + PW}" y1="{y(10 ** e):.1f}" y2="{y(10 ** e):.1f}" stroke="#e6dcc8"/>')
            o.append(f'<text x="{x0 - 10}" y="{y(10 ** e) + 4:.1f}" font-size="14" text-anchor="end" fill="#6f6a63">{ {-2: "0.01ms", -1: "0.1ms", 0: "1ms", 1: "10ms", 2: "0.1초", 3: "1초", 4: "10초"}[e] }</text>')
        for i, a in enumerate(AGES):
            o.append(f'<text x="{x(i):.1f}" y="{T + PH + 24}" font-size="14" text-anchor="middle" fill="#6f6a63">{a:g}일 전</text>')
        for m, c in col.items():
            v = [st.median(cell(world, a, m, "ms")) for a in AGES]
            o.append(f'<polyline fill="none" stroke="{c}" stroke-width="{3 if m == "ours" else 2}" stroke-linejoin="round" points="' + " ".join(f"{x(i):.1f},{y(q):.1f}" for i, q in enumerate(v)) + '"/>')
            for i, q in enumerate(v):
                o.append(f'<circle cx="{x(i):.1f}" cy="{y(q):.1f}" r="4.5" fill="{c}" stroke="#fffaf0" stroke-width="2"/>')
    lx = 84
    for m, name in (("ours", "영향받은 사건만(이 방식)"), ("snapshot", "고친 날 저장본부터 전부"), ("plain", "고친 날 저장본부터 전부(이력 안 남김)")):
        o.append(f'<rect x="{lx}" y="{H - 30}" width="18" height="4" rx="2" fill="{col[m]}"/><text x="{lx + 25}" y="{H - 24}" font-size="15" fill="#2b2a33">{name}</text>')
        lx += 268
    o.append("</svg>")
    (ROOT / "docs/images").mkdir(parents=True, exist_ok=True)
    (ROOT / "docs/images/redo.svg").write_text("\n".join(o) + "\n", encoding="utf-8")


chart()
main = [r for r in trials if r["off"] == "none"]
offs = {}
for r in trials:
    if r["off"] != "none":
        q = offs.setdefault(r["off"], [0, 0])
        q[0] += int(r["failed"]); q[1] += int(r["trials"])
S = lambda k: sum(int(r[k]) for r in main)
of = lambda kind: [r for r in storm if r["kind"] == kind]
up = {k["at_ms"]: int(k["extra"]) for k in of("kill")}
alive = [float(s["value"]) for s in of("stop") if up[s["at_ms"]] >= 3]
broken = [s for s in of("stop") if up[s["at_ms"]] < 3]
cut = sum(s["extra"] == "1" for s in of("stop"))
silent = sum(float(r["value"]) < 0 for r in of("answer"))
kills = int(of("kills")[0]["value"])
lost, acked = int(of("lost")[0]["value"]), int(of("lost")[0]["extra"])
answers, shown, checks = [float(r["value"]) for r in of("answer") if float(r["value"]) >= 0], [float(r["value"]) for r in of("shown")], of("verify")
wrong = sum(max(0, int(r["value"])) for r in checks)
done = [r for r in checks if int(r["value"]) >= 0]
seconds = 360


FONT = "Pretendard,'Apple SD Gothic Neo','Malgun Gothic',sans-serif"


def picture(name, w, h, label, parts):
    head = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" font-family="{FONT}" role="img" aria-label="{label}">'
    (ROOT / "docs/images" / name).write_text("\n".join([head, f'<rect width="{w}" height="{h}" rx="16" fill="#fffaf0"/>', *parts, "</svg>"]) + "\n", encoding="utf-8")


def put(x, y, s, size=15, fill="#2b2a33", weight=500, anchor="start"):
    return f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" font-weight="{weight}" fill="{fill}" text-anchor="{anchor}">{s}</text>'


def stats_picture():
    cards = [(n(S("kills")), "번", "가상 시계 시험에서", "서버를 강제 종료"), (n(S("failed")), "판", f"그 시험 {n(S('trials'))}판 가운데", "정답과 달랐던 판"),
             (n(lost), "개", f"실제 서버를 {n(kills)}번 끄는 동안", f"사라진 수정({n(acked)}개 중)"), (f"{st.median(alive) / 1000:.2f}", "초", "실제 서버가 꺼진 뒤", "마을이 멈춘 시간(중앙값)")]
    o = []
    for i, (big, unit, a, b) in enumerate(cards):
        x = 135 + i * 270
        if i:
            o.append(f'<line x1="{i * 270}" x2="{i * 270}" y1="34" y2="156" stroke="#e6dcc8" stroke-width="2"/>')
        o.append(f'<text x="{x}" y="84" text-anchor="middle" font-weight="800" fill="#d4532b" font-size="50">{big}<tspan font-size="25" dx="3">{unit}</tspan></text>')
        o += [put(x, 120, a, 17, "#6f6a63", anchor="middle"), put(x, 145, b, 17, "#2b2a33", 700, "middle")]
    picture("stats.svg", 1080, 180, ", ".join(f"{a} {b} {big}{unit}" for big, unit, a, b in cards), o)


def storm_picture():
    """실제 서버를 죽인 6분을 그대로 펼친다. 세 줄의 가로축이 같다"""
    X0, X1 = 196, 1010
    x = lambda t: X0 + (X1 - X0) * int(t) / (seconds * 1000)
    o = [put(28, 42, f"서버를 {n(kills)}번 끈 {seconds // 60}분", 21, weight=800), put(28, 68, "프로세스 5개를 실제로 강제 종료하면서, 그동안 과거를 계속 고쳤습니다", 15, "#6f6a63")]
    o += [put(28, 110, "서버를 끈 순간", 15, weight=700), put(28, 129, "긴 줄은 두 대를 함께", 13, "#6f6a63"), put(28, 176, "마을이 멈춘 시간", 15, weight=700), put(28, 238, "기록됐다고 답한", 15, weight=700), put(28, 259, "수정(누적)", 15, weight=700)]
    for r in of("kill"):
        two = int(r["value"]) == 2
        o.append(f'<rect x="{x(r["at_ms"]) - 1.5:.1f}" y="{94 if two else 100}" width="3" height="{36 if two else 24}" rx="1.5" fill="#d4532b"/>')
    o.append(f'<rect x="{X0}" y="158" width="{X1 - X0}" height="26" rx="5" fill="#dcead0"/>')
    for r in of("stop"):
        o.append(f'<rect x="{x(r["at_ms"]):.1f}" y="158" width="{max(1.5, x(float(r["value"])) - X0):.1f}" height="26" fill="{"#8a919c" if up[r["at_ms"]] >= 3 else "#3b4252"}"/>')
    done_at = sorted(int(r["at_ms"]) for r in of("answer") if float(r["value"]) >= 0)
    top, base = 214, 344
    y = lambda k: base - (base - top) * k / len(done_at)
    pts = [(x(t), y(k + 1)) for k, t in enumerate(done_at)]
    line = " ".join(f"{a:.1f},{b:.1f}" for a, b in pts)
    o += [f'<polygon fill="#d4532b" opacity=".13" points="{X0},{base} {line} {pts[-1][0]:.1f},{base}"/>', f'<polyline fill="none" stroke="#d4532b" stroke-width="3" stroke-linejoin="round" points="{line}"/>']
    o.append(f'<line x1="{X0}" x2="{X1}" y1="{base}" y2="{base}" stroke="#cfc4ac"/>')
    for m in range(seconds // 60 + 1):
        o.append(put(x(m * 60000), base + 22, f"{m}분", 14, "#6f6a63", anchor="middle"))
    o += [put(X0 + 14, top + 34, f"{n(acked)}개 중 사라진 것 {n(lost)}개", 22, weight=800), put(X0 + 14, top + 58, f"정답과 {len(done)}번 비교해 틀린 칸 {n(wrong)}개", 15, "#6f6a63")]
    key = [("#dcead0", "마을이 움직임"), ("#8a919c", "멈춤(과반이 살아 있음, 곧 이어받음)"), ("#3b4252", "멈춤(과반이 죽음, 돌아올 때까지 기다림)")]
    lx = X0
    for c, name in key:
        o += [f'<rect x="{lx}" y="{base + 42}" width="16" height="16" rx="4" fill="{c}"/>', put(lx + 23, base + 55, name, 14)]
        lx += 52 + 11.2 * len(name)
    picture("storm.svg", 1080, 422, f"{seconds // 60}분 동안 서버를 {n(kills)}번 끄면서 답한 수정 {n(acked)}개 중 사라진 것 {n(lost)}개", o)


def seek_picture():
    o = [put(28, 42, "3초 안에 바라는 지금을 만드는 과거를 찾은 비율", 21, weight=800), put(28, 68, f"같은 세계, 같은 소원 {len(tries('ours'))}번", 15, "#6f6a63")]
    for i, (m, name) in enumerate(WAY.items()):
        q, y = tries(m), 92 + i * 48
        part, me = hit(q) / len(q), m == "ours"
        o += [put(290, y + 21, "이 방식(거슬러 올라가고, 넓게 퍼지면 전환)" if me else name, 15 if not me else 14, weight=800 if me else 500, anchor="end"),
              f'<rect x="306" y="{y}" width="620" height="30" rx="4" fill="#f1e8d5"/>', f'<rect x="306" y="{y}" width="{620 * part:.1f}" height="30" rx="4" fill="{"#d4532b" if me else "#8a919c"}"/>',
              put(940, y + 21, f"{100 * part:.0f}%", 18, weight=800), put(992, y + 21, f"{hit(q)}번", 14, "#6f6a63")]
    picture("seek.svg", 1080, 298, "찾은 비율: " + ", ".join(f"{name} {100 * hit(tries(m)) / len(tries(m)):.0f}%" for m, name in WAY.items()), o)


stats_picture()
storm_picture()
seek_picture()

doc = f"""# 실험 결과

이 문서는 scripts/make-results-doc.py가 results/의 파일로 만든다. 손으로 고치지 않는다. 4코어 리눅스 컨테이너(메모리 15GB, Java 21)에서 쟀고, 세계는 모두 합성이다.

## 1. 과거 고치기: 얼마나 다시 계산하나
25일이 지난 세계에서 과거를 하나 고치고 지금을 다시 만든다. 나무 심기와 번개 치기를 반씩 했고, 실제로 효과가 있는 자리만 골랐다. 네 방식 모두 같은 세계와 같은 수정, 스레드 하나다. 저장본은 하루마다 있다. 수정마다 결과를 정답과 비교했고 모두 같았다.

256×256칸 세계 3개, 시점마다 수정 18번. 하루치 사건은 시점에 따라 다르지만 처음부터 전부 돌리면 약 {n(st.median(cell(256, 1, "scratch", "events")))}개다.

{redo_table(256)}

512×512칸 세계 2개, 시점마다 수정 8번. 처음부터 전부 돌리면 약 {n(st.median(cell(512, 1, "scratch", "events")))}개다.

{redo_table(512)}

![세계 크기별로 다시 계산하는 시간](images/redo.svg)

읽는 법
- 세계가 네 배로 커지면 전부 다시 돌리는 방식은 네 배 넘게 느려진다. 이 방식은 영향받은 만큼만 걸려서, 며칠 안쪽의 수정은 세계 크기와 거의 상관이 없다. 아주 오래된 수정은 이 방식도 함께 느려진다.
- 오래된 수정일수록 영향이 넓게 퍼져 이득이 준다. 최악의 수정에서는 이력을 남기지 않는 단순한 프로그램보다 느릴 때도 있다. 사건 하나를 다시 실행하는 값이 더 비싸기 때문이다.
- 이력을 남기지 않는 방식은 빠르지만, 한 번 돌리고 나면 과거로 돌아가 보거나 이유를 거슬러 올라갈 수 없다.

## 2. 바라는 지금에서 거꾸로 찾기
26일이 지난 256×256칸 세계 3개에서, 최근 20일 안의 과거를 한 번 고쳐 바라는 지금을 만드는 답을 찾는다. 소원마다 자리 {len(tries("ours", 0))}곳을 무작위로 골랐고, 네 방식에 같은 소원, 3초, 스레드 하나를 줬다. 화면에서는 코어의 절반으로 8초 동안 찾는다. 바라는 곳에서 5칸 안쪽과 하루가 안 지난 과거는 고치지 못한다. 가장 좋은 답은 모두 정답 프로그램으로 따로 돌려, 점수와 달라진 칸 수가 같은지 확인했다.

답을 찾은 횟수

{seek_table()}

답의 질

{gain_table()}

읽는 법
- 못 찾았다고 해서 그런 과거가 없다는 뜻은 아니다. 3초 안에 본 후보 중에 없었다는 뜻이다.
- 이미 살 만큼 사는 마을은 주민이 거의 늘지 않는다. 마을마다 집 수에 한도가 있기 때문이다.
- 답이 바꾼 칸이 많으면 바라던 것 말고도 많은 것이 달라진다. 이 방식은 덜 바꾸는 답을 앞에 놓는다.

## 3. 가상 시계 시험: 서버를 계속 죽여도 맞나
서버 5대의 코드 전체를 가상 시계와 가상 네트워크에서 돌린다. 한 판은 가상 시간 12초 동안 과거를 계속 고치면서 서버를 죽이고, 멈추고, 연결을 끊고, 소식을 잃게 한다. 끝나면 정답과 비교하고, 구역마다 두 벌이 모두 확인받은 상태로 돌아왔는지도 본다.

{table(["항목", "값"], [["판 수", n(S("trials"))], ["강제 종료", n(S("kills")) + "번"], ["그중 과거를 다시 계산하는 중을 노린 종료", n(S("kills_during_redo")) + "번"], ["일시 정지, 연결 단절", f'{n(S("pauses"))}번, {n(S("cuts"))}번'], ["다섯 대 모두 종료", n(S("blackouts")) + "번"], ["기록됐다고 답한 수정과 취소", n(S("acked")) + "개"], ["도는 도중에 정답과 비교한 횟수", n(S("mid_checks")) + "번"], ["**실패한 판(세계가 다르거나, 답한 수정이 사라지거나, 제 모양으로 돌아오지 못함)**", f'**{n(S("failed"))}**']])}

### 저장 간격 방식과 비교
같은 판의 같은 종료 시각과 같은 수정을, 구역마다 서버 한 대가 맡고 일정 간격으로 저장하는 방식에 넣어 계산했다. 답한 뒤 다음 저장 전에 그 서버가 죽으면 잃은 것으로 센다. 실제로 만들어 돌린 것이 아니라 기록으로 계산한 값이다.

{table(["방식", "답한 수정", "잃은 수정"], [["5초마다 저장", n(S("edits")), f'{n(S("lost_save5"))}개({100 * S("lost_save5") / S("edits"):.1f}%)'], ["1초마다 저장", n(S("edits")), f'{n(S("lost_save1"))}개({100 * S("lost_save1") / S("edits"):.1f}%)'], ["이 방식", n(S("edits")), "**0개**" if S("failed") == 0 else "실패한 판 확인 필요"]])}

### 안전장치를 끄면 시험이 잡아내나
시험이 느슨해서 통과하는 것이 아닌지 보려고 안전장치를 하나씩 끄고 본 시험과 같은 시드로 돌렸다. 하나라도 실패하면 잡아낸 것이다. 1,000판에서 한 번도 안 나온 것은 5,000판으로 넓혔다.

{table(["끈 것", "실패한 판"], [[OFF[k], f'{n(a)} / {n(b)}'] for k, (a, b) in offs.items()])}

실패 비율이 낮은 것은 여러 장애가 짧은 순간에 겹쳐야 드러나는 문제다. 그런 문제는 이 시험이 한 번에 잡아 준다고 기대할 수 없고, 실패 0판도 남은 문제가 없다는 증명은 아니다.

## 4. 실제 서버를 {seconds // 60}분 동안 계속 죽이기
진짜 프로세스 5개를 띄우고, 화면과 같은 통로로 0.3~1초마다 과거를 고치면서 살아 있는 서버를 강제 종료했다. 앞의 4분은 5~8초마다, 뒤의 2분은 과반이 자주 무너지도록 2.5~4.5초마다 죽였다. 여섯 번에 한 번은 두 대를 잇달아 죽였다. 죽은 서버는 7초 뒤 다시 켜진다.

{table(["항목", "값"], [["강제 종료한 서버", f"{n(kills)}대"], ["기록됐다고 답한 수정", f"{n(acked)}개"], ["**그중 사라진 수정**", f"**{n(lost)}개**"], ["20초 안에 답을 못 준 수정(기록됐다고 말하지 않음)", f"{n(silent)}개"], ["정답과 비교", f"{len(done)}번, 틀린 칸 {n(wrong)}개"], [f"종료 뒤 세계가 멈춘 시간, 과반이 살아 있을 때 {len(alive)}번(중앙값 / 최대)", f"{ms(st.median(alive))} / {ms(max(alive))}"], [f"같은 시간, 과반이 죽었을 때 {len(broken)}번(중앙값 / 최대)", f'{ms(st.median(float(s["value"]) for s in broken))} / {ms(max(float(s["value"]) for s in broken))}'], ["수정에 답하기까지(중앙값 / 95%)", f"{ms(st.median(answers))} / {ms(pct(answers, .95))}"], ["수정이 화면에 확정되기까지(중앙값 / 95%)", f"{ms(st.median(shown))} / {ms(pct(shown, .95))}"]])}

과반이 죽으면 서버가 돌아올 때까지 멈추는 것이 맞는 동작이다. 답과 확정의 95% 값이 큰 것도 그 시간이 들어 있어서다. 상태를 0.1초마다 받아 재므로 시간에는 0.1초쯤의 오차가 있다. 다음 종료 때까지 다시 움직이지 않은 {cut}번은 그때까지만 쟀으므로 실제로는 더 길다.
"""
(ROOT / "docs/RESULTS.md").write_text(doc, encoding="utf-8")

summary = f"![가상 시계 시험 {n(S('trials'))}판에서 서버를 {n(S('kills'))}번 강제 종료했고 정답과 달랐던 판은 {n(S('failed'))}판. 실제 서버를 {n(kills)}번 끄는 동안 사라진 수정은 {n(acked)}개 중 {n(lost)}개, 마을이 멈춘 시간은 중앙값 {ms(st.median(alive))}](docs/images/stats.svg)"


def short(world):
    return [[f"{a:g}일 전", f'{st.median(100 * o / s for o, s in zip(cell(world, a, "ours", "events"), cell(world, a, "snapshot", "events"))):.2f}%', f'**{ms(st.median(cell(world, a, "ours", "ms")))}**', ms(st.median(cell(world, a, "plain", "ms"))), ms(st.median(cell(world, a, "snapshot", "ms")))] for a in AGES]


results = f"""{table(["고친 때", "다시 실행한 사건", "이 방식", "저장본부터 전부(이력 안 남김)", "저장본부터 전부"], short(512))}

512×512칸 세계에서 과거를 하나 고친 뒤 지금을 다시 만든 시간의 중앙값입니다. 오래된 수정일수록 영향이 넓게 퍼져 이득이 줄고, 최악의 수정은 {ms(max(cell(512, AGES[-1], "ours", "ms")))}가 걸렸습니다.

| 3초 안에 바라는 지금을 만드는 과거 찾기 | 찾은 횟수 |
|---|---|
{chr(10).join(f'| {name} | {"**" if m == "ours" else ""}{len(tries(m))}번 중 {hit(tries(m))}번{"**" if m == "ours" else ""} |' for m, name in WAY.items())}

| 서버를 죽이면서 | 결과 |
|---|---|
| 가상 시계 시험 {n(S("trials"))}판, 강제 종료 {n(S("kills"))}번 | 실패 {n(S("failed"))}판 |
| 같은 장애에서 5초마다 저장하는 방식이었다면(계산) | 수정 {n(S("edits"))}개 중 {n(S("lost_save5"))}개를 잃음 |
| 안전장치 {len(offs)}개를 하나씩 끄고 다시 돌리면 | {sum(a > 0 for a, b in offs.values())}개를 시험이 잡아냄 |
| 실제 서버 5개를 {seconds // 60}분 동안 {n(kills)}대 종료 | 사라진 수정 {n(lost)}개, 틀린 칸 {n(wrong)}개 |
| 수정이 화면에 확정되기까지 | 중앙값 {ms(st.median(shown))}, 95% {ms(pct(shown, .95))}(과반이 죽어 있던 시간 포함) |"""

f = ROOT / "README.md"
if f.exists():
    t = f.read_text(encoding="utf-8")
    for name, body in (("summary", summary), ("results", results)):
        t = re.sub(rf"(<!-- {name}:start.*?-->\n).*?(<!-- {name}:end -->)", lambda m: m[1] + body + "\n" + m[2], t, flags=re.S)
    f.write_text(t, encoding="utf-8")
print("docs/RESULTS.md, docs/images의 그래프, README.md를 만들었습니다")
