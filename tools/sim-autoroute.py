#!/usr/bin/env python3
"""
M5 F1 自动选路 —— 选路逻辑的推演器（与 RouterProber.pick() / AutoRoutePrefs.canAutoSwitch()
逐行对应）。真机只有 1 台路由器，无法覆盖「多台」分支，所以用这份模拟把决策树跑全。

**权威版本是 `app/src/test/java/.../RouterProberTest.kt`（17 个用例，跑在真代码上）。**
这份 Python 是它的「场景目录 + 时序推演」补充：多轮循环、冷却窗口的先后顺序、
「网络变化 vs 轮询」去重这些跨时间的场景，JUnit 里写起来比这里啰嗦。
两者结论必须一致；改了 Kotlin 的判定就同步改这里。

对应关系：
  reachable()        ~ RouterProber.requestVersion() != null
  probe_all()        ~ RouterProber.probeAll()
  pick()             ~ RouterProber.decide()（pick() 只负责取数据）
  can_auto_switch()  ~ AutoRoutePrefs.canAutoSwitch()
  decide()           ~ NodeMonitorService.maybeAutoRoute()
"""
import json
import sys

PROBE_TIMEOUT_MS = 3000
MANUAL_PROTECT_MS = 30 * 60 * 1000
MIN_AUTO_GAP_MS = 10 * 60 * 1000
POLL_INTERVAL_MS = 5 * 60 * 1000
MIN_PROBE_GAP_MS = 20 * 1000
REQUIRED_CONSECUTIVE_FAILURES = 2


def probe_all(profiles, reachable_ids):
    """并行探测，返回顺序与 profiles 一致（真机上是 async/await 并行）"""
    out = []
    for p in profiles:
        ok = p["id"] in reachable_ids
        out.append({
            "routerId": p["id"],
            "routerName": p["name"],
            "reachable": ok,
            "version": "v1.18.0" if ok else None,
            "latencyMs": 12 if ok else None,
        })
    return out


def pick(profiles, reachable_ids, active_id):
    """RouterProber.pick() 的逐行翻译"""
    if len(profiles) < 2:
        return {"profiles": profiles, "results": [], "active": None, "pick": None}

    active = next((p for p in profiles if p["id"] == active_id), None)
    results = probe_all(profiles, reachable_ids)
    reachable = [r for r in results if r["reachable"]]
    active_reachable = any(r["routerId"] == active["id"] and r["reachable"] for r in results) if active else False

    if active_reachable:
        return {"profiles": profiles, "results": results, "active": active, "pick": None}

    candidates = [r for r in reachable if r["routerId"] != (active["id"] if active else None)]
    if len(candidates) != 1:
        return {"profiles": profiles, "results": results, "active": active, "pick": None}

    target = next((p for p in profiles if p["id"] == candidates[0]["routerId"]), None)
    if target is None:
        return {"profiles": profiles, "results": results, "active": active, "pick": None}

    reason = (f"{active['name']} 不可达，{target['name']} 可达" if active
              else f"没有激活的路由器，{target['name']} 可达")
    return {"profiles": profiles, "results": results, "active": active,
            "pick": {"from": active, "to": target, "reason": reason}}


def can_auto_switch(now, last_manual, last_auto):
    """AutoRoutePrefs.canAutoSwitch()"""
    if now - last_manual < MANUAL_PROTECT_MS:
        return False
    if now - last_auto < MIN_AUTO_GAP_MS:
        return False
    return True


class Service:
    """NodeMonitorService 的自动选路状态机（只保留与决策有关的部分）"""

    def __init__(self, profiles, active_id, now=1_700_000_000_000):
        self.profiles = profiles
        self.active_id = active_id
        self.now = now
        self.failures = 0
        self.last_probe_at = 0
        self.last_manual = 0
        self.last_auto = 0
        self.enabled = True
        self.switches = []
        self.notes = []

    def maybe_auto_route(self, reachable_ids):
        if not self.enabled:
            return "disabled"
        if len(self.profiles) < 2:
            return "single-router: no-op"          # 只有 1 台 → 完全不动作
        if self.now - self.last_probe_at < MIN_PROBE_GAP_MS:
            return "dedup: too soon"
        self.last_probe_at = self.now

        out = pick(self.profiles, reachable_ids, self.active_id)
        active = out["active"]
        if active is None:
            return "no active"

        active_result = next((r for r in out["results"] if r["routerId"] == active["id"]), None)
        if active_result and active_result["reachable"]:
            self.failures = 0
            return "active reachable: no-op"

        self.failures += 1
        if self.failures < REQUIRED_CONSECUTIVE_FAILURES:
            self.notes.append(f"unreachable {self.failures}/{REQUIRED_CONSECUTIVE_FAILURES}")
            return "wait for 2nd consecutive failure"

        p = out["pick"]
        if p is None:
            others = sum(1 for r in out["results"] if r["reachable"] and r["routerId"] != active["id"])
            self.failures = 0
            if others > 1:
                self.notes.append(f"{others} others reachable -> HOLD")
                return "MULTI-REACHABLE: no switch"
            self.notes.append("all unreachable -> HOLD")
            return "all unreachable: no switch"

        if not can_auto_switch(self.now, self.last_manual, self.last_auto):
            self.failures = 0
            return "cooldown/protection: no switch"

        self.active_id = p["to"]["id"]
        self.last_auto = self.now
        self.failures = 0
        self.switches.append({"from": (p["from"] or {}).get("name", ""), "to": p["to"]["name"],
                              "reason": p["reason"]})
        return f"SWITCHED -> {p['to']['name']}"

    def manual_switch(self, to_id):
        self.active_id = to_id
        self.last_manual = self.now


HOME = {"id": "home", "name": "家里"}
OFFICE = {"id": "office", "name": "公司"}
LAB = {"id": "lab", "name": "实验室"}

results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond), detail))
    print(f"  {'PASS' if cond else 'FAIL'}  {name}" + (f"   [{detail}]" if detail else ""))


print("=" * 72)
print("场景 1：真机现状 —— 只有 1 台路由器（默认 / 192.168.66.1:9090）")
print("=" * 72)
svc = Service([{"id": "a06e067c", "name": "默认"}], "a06e067c")
r = svc.maybe_auto_route({"a06e067c"})
check("单路由器不动作", r == "single-router: no-op", r)
check("单路由器不探测（不浪费 3 秒）", svc.last_probe_at == 0)
r = svc.maybe_auto_route(set())
check("单路由器 + 不可达也不动作", r == "single-router: no-op", r)
check("单路由器无任何切换", len(svc.switches) == 0)

print()
print("=" * 72)
print("场景 2：两台路由器，当前（家里）不可达，公司可达 → 切")
print("=" * 72)
svc = Service([HOME, OFFICE], "home")
r = svc.maybe_auto_route({"office"})
check("第 1 次失败不切（等连续 2 次）", r == "wait for 2nd consecutive failure", r)
check("第 1 次失败无切换", len(svc.switches) == 0)
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route({"office"})
check("第 2 次失败切到公司", r == "SWITCHED -> 公司", r)
check("切换目标正确", svc.active_id == "office")
check("切换理由正确", svc.switches[0]["reason"] == "家里 不可达，公司 可达", svc.switches[0]["reason"])
check("记了自动切换时间戳", svc.last_auto == svc.now)
check("失败计数已清零", svc.failures == 0)

print()
print("=" * 72)
print("场景 3：当前可达 + 另一台也可达 → 不切（最关键约束）")
print("=" * 72)
svc = Service([HOME, OFFICE], "home")
r = svc.maybe_auto_route({"home", "office"})
check("当前可达时不切", r == "active reachable: no-op", r)
check("无切换", len(svc.switches) == 0)

print()
print("=" * 72)
print("场景 4：当前不可达 + 两台别的都可达 → 不切（避免来回跳）")
print("=" * 72)
svc = Service([HOME, OFFICE, LAB], "home")
svc.maybe_auto_route({"office", "lab"})
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route({"office", "lab"})
check("多台可达时不切", r == "MULTI-REACHABLE: no switch", r)
check("无切换", len(svc.switches) == 0)
check("日志说明了原因", "2 others reachable -> HOLD" in svc.notes, svc.notes[-1] if svc.notes else "")
# 注意要越过 20 秒去重窗口（正好 20 秒会被判成「太近了」）
svc.now += POLL_INTERVAL_MS + 30 * 1000
r = svc.maybe_auto_route({"office", "lab"})
check("再来一轮仍然不切（不会来回跳）", r == "wait for 2nd consecutive failure", r)
svc.now += POLL_INTERVAL_MS + 30 * 1000
r = svc.maybe_auto_route({"office", "lab"})
check("第三轮还是 HOLD", r == "MULTI-REACHABLE: no switch", r)
check("三轮下来一次都没切", len(svc.switches) == 0)

print()
print("=" * 72)
print("场景 5：全部不可达 → 不切，进程不崩")
print("=" * 72)
svc = Service([HOME, OFFICE], "home")
svc.maybe_auto_route(set())
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route(set())
check("全不可达不切", r == "all unreachable: no switch", r)
check("无切换", len(svc.switches) == 0)
check("有日志", "all unreachable -> HOLD" in svc.notes, svc.notes[-1] if svc.notes else "")

print()
print("=" * 72)
print("场景 6：手动切换 30 分钟保护")
print("=" * 72)
svc = Service([HOME, OFFICE], "home")
svc.manual_switch("office")                      # 用户手动切到公司
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route({"home"})               # 家里又可达了
svc.now += POLL_INTERVAL_MS
r2 = svc.maybe_auto_route({"home"})
check("保护期内不切回来", r2 == "cooldown/protection: no switch", r2)
check("保护期内无切换", len(svc.switches) == 0)
svc.now += MANUAL_PROTECT_MS + 1
svc.maybe_auto_route({"home"})
svc.now += POLL_INTERVAL_MS
r3 = svc.maybe_auto_route({"home"})
check("保护期过了之后切回家里", r3 == "SWITCHED -> 家里", r3)

print()
print("=" * 72)
print("场景 7：自动切换间隔 ≥ 10 分钟（防抖）")
print("=" * 72)
svc = Service([HOME, OFFICE], "home")
svc.maybe_auto_route({"office"})
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route({"office"})
check("第一次自动切换发生", r == "SWITCHED -> 公司", r)
# 模拟「公司也挂了、家里又活了」—— 3 分钟后想切回来
svc.now += 3 * 60 * 1000
svc.maybe_auto_route({"home"})
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route({"home"})
check("10 分钟内不再自动切（防抖）", r == "cooldown/protection: no switch", r)
check("只有 1 次切换", len(svc.switches) == 1)
svc.now += MIN_AUTO_GAP_MS
svc.maybe_auto_route({"home"})
svc.now += POLL_INTERVAL_MS
r = svc.maybe_auto_route({"home"})
check("冷却过了可以切", r == "SWITCHED -> 家里", r)

print()
print("=" * 72)
print("场景 8：5 分钟轮询 vs 网络变化触发的去重")
print("=" * 72)
svc = Service([HOME, OFFICE], "home")
r = svc.maybe_auto_route({"office"})
svc.now += 5 * 1000                              # 网络变化紧跟轮询
r2 = svc.maybe_auto_route({"office"})
check("20 秒内重复触发被去重", r2 == "dedup: too soon", r2)
check("只探了一次", svc.last_probe_at == svc.now - 5 * 1000)

print()
print("=" * 72)
print("场景 9：探测顺序 / 选择顺序（3 台，激活的是中间那台）")
print("=" * 72)
svc = Service([HOME, LAB, OFFICE], "lab")
out = pick([HOME, LAB, OFFICE], {"home"}, "lab")
check("返回顺序与列表一致", [r["routerName"] for r in out["results"]] == ["家里", "实验室", "公司"])
check("激活的不可达 → 选中唯一可达的那台", out["pick"] and out["pick"]["to"]["name"] == "家里")
out = pick([HOME, LAB, OFFICE], set(), "lab")
check("全不可达 → pick 为 null", out["pick"] is None)
out = pick([HOME, LAB, OFFICE], {"home", "office"}, "lab")
check("两台可达 → pick 为 null", out["pick"] is None)

print()
print("=" * 72)
print("场景 10：没有激活路由器（配置被清空过）")
print("=" * 72)
out = pick([HOME, OFFICE], {"office"}, None)
check("没有激活时选第一台可达的", out["pick"] and out["pick"]["to"]["name"] == "公司")
check("理由说明没有激活路由器", "没有激活的路由器" in out["pick"]["reason"], out["pick"]["reason"])
out = pick([HOME, OFFICE], {"home", "office"}, None)
check("没有激活 + 两台可达 → 不切", out["pick"] is None)

print()
print("=" * 72)
print("场景 11：超时常量")
print("=" * 72)
check("单台探测超时 3 秒", PROBE_TIMEOUT_MS == 3000)
check("手动保护 30 分钟", MANUAL_PROTECT_MS == 30 * 60 * 1000)
check("自动间隔 10 分钟", MIN_AUTO_GAP_MS == 10 * 60 * 1000)
check("轮询 5 分钟", POLL_INTERVAL_MS == 5 * 60 * 1000)

fails = [n for n, ok, _ in results if not ok]
print()
print("=" * 72)
print(f"汇总：{len(results) - len(fails)} 通过 / {len(fails)} 失败")
if fails:
    print("失败项：" + ", ".join(fails))
print("=" * 72)
sys.exit(1 if fails else 0)
