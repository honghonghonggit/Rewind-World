"""비교 실험을 모두 다시 돌려 results/에 저장한다. 시간을 재므로 다른 작업 없이 혼자 돌릴 것.
사용: python scripts/experiments.py [redo] [seek] [trials] [storm]   (빼면 모두)"""
import os, pathlib, subprocess, sys

root = pathlib.Path(__file__).resolve().parent.parent
jar, out = root / "server/target/rewind-world.jar", root / "results"
what = sys.argv[1:] or ["redo", "seek", "trials", "storm"]


def java(*a, main):
    java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if "JAVA_HOME" in os.environ else "java"
    cmd = [java, *[x for x in a if str(x).startswith("-")], "-cp", str(jar), "dev.rewind." + main, *[str(x) for x in a if not str(x).startswith("-")]]
    print(">", main, *a, flush=True)
    subprocess.run(cmd, check=True)


if "redo" in what:
    java("-Xmx3g", 256, 3, 6, out / "redo-256.csv", main="lab.Redo")
    java("-Xmx8g", 512, 2, 4, out / "redo-512.csv", main="lab.Redo")
if "seek" in what:
    f = out / "seek.csv"
    f.unlink(missing_ok=True)
    for seed in (1, 2, 3):
        java("-Xmx3g", 256, seed, 5, 3, f, main="lab.Seek")
if "trials" in what:
    f = out / "trials.csv"
    f.unlink(missing_ok=True)
    for i in range(5):
        java(f"-Dcsv={f}", 1 + i * 1000, 1000, main="sim.Trial")
    for off in ["majority", "sync", "fold", "resync", "inflight", "doubt", "early"]:
        java(f"-Dcsv={f}", 1, 1000, 1, off, 1, main="sim.Trial")
    java(f"-Dcsv={f}", 1001, 4000, 1, "doubt", 1, main="sim.Trial")  # 드물게 나는 문제라 본 시험과 같은 5,000판을 채운다
if "storm" in what:
    java(360, out / "storm.csv", main="lab.Storm")
