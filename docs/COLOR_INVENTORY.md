# JS 硬编码颜色清单与 CSS 变量迁移

日期：2026-12-26　范围：`app/src/main/assets/web/` 下 5 个 `page-*.js`
关联：`docs/UI_RESEARCH.md` §2.2.6、`docs/THEME.md` §1、`docs/VISUAL.md`

---

## 0. 结论速览

| 指标 | 改前 | 改后 |
|---|---|---|
| JS 里的十六进制色值（`#[0-9a-f]{3,8}`） | **57** 处 | **5** 处（全是 canvas 的 `cssVar()` 兜底值，不是样式） |
| JS 里的 `rgb()` / `rgba()` 字面量 | **17** 处 | **0** 处（5 处是 `withAlpha()` 的字符串模板） |
| 合计颜色字面量 | **74** | **0**（样式层面） |
| 新增 CSS 变量 | — | **11** 个（`:root` 9 个 + amoled/soft 覆盖各 2 个） |
| `style.css` 里硬编码 `#fff` | 4 处 | 0 处（→ `var(--on-accent)`） |

> **口径差异（重要）**：`docs/UI_RESEARCH.md` / `docs/THEME.md` 记的是「约 81 处」。
> 实测口径 `grep -oP '#[0-9a-fA-F]{3,8}\b' + rgba?\([^)]*\)` 在 `HEAD` 上是 **74** 处：
> `page-net 53`（44 hex + 9 rgb）✅、`page-sub 17`（10 + 7）✅、`page-history 1` ✅、
> `page-settings 1`（1 rgba）✅，但 **`page-proxy` 是 2 不是 9**（HEAD 版整个文件只有
> `#fbbf24` / `#6b7280` 两个色值，无 rgba）。文档那个 9 对不上任何一种统计方式。
>
> 本次按 **74 处全口径**做（hex + rgb/rgba 都算）。

---

## 1. 清单：按颜色值统计

### 1.1 十六进制（57 处）

| 颜色值 | 次数 | 位置（HEAD 版行号） | 用途 | 对应变量 |
|---|---|---|---|---|
| `#ef4444` | 9 | net 38/199/569/590/597/856/887/894、sub 1027 | 错误状态文字、`断开全部`按钮底、`确认删除`按钮底 | `var(--red)`（文字/底）、`var(--on-danger)`（上面那层白字） |
| `#22c55e` | 8 | net 171/193/577/702/706/718/864、sub 188 | 上传量、`已连接`状态、上行图例、订阅徽章文字 | `var(--green)` |
| `#8a8aa0` | 6 | net 39/480/563/850/969、sub 188 | 次级文字、`调试`级别、未选中页签文字 | `var(--muted)` |
| `#60a5fa` | 5 | net 172/194/704/708、history 412 | **下载量**（与上传绿对称） | `var(--blue)` ⚠️ 新增 |
| `#26263a` | 5 | net 468/968、sub 190/1091/1158 | 描边、分隔线、未选中页签描边 | `var(--border)` |
| `#6366f1` | 4 | net 36/455/632/968 | 强调：`信息`级别、选中页签/按钮描边 | `var(--accent-base)` |
| `#f59e0b` | 3 | net 37/602/899 | 警告状态文字 | `var(--amber)`（`--amber` 实际值 `#fbbf24`） |
| `#c7d2fe` | 3 | net 455/632/969 | 选中页签 / 按钮文字 | `var(--accent-text-2)` |
| `#5a5a72` | 3 | net 492/766/819 | **日志时间戳**、canvas 刻度文字 | `var(--muted)` ⚠️ 原为 2.71:1 |
| `#15151d` | 2 | net 468/968 | 日志面板底、未选中页签底 | `var(--card)` |
| `#fbbf24` | 1 | proxy 246 | 收藏星（已收藏） | `var(--amber)` |
| `#6b7280` | 1 | proxy 246 | 收藏星（未收藏） | `var(--muted)` ⚠️ 原为 3.75:1 |
| `#a5b4fc` | 1 | net 384 | 规则类型徽章文字 | `var(--accent-text)` |
| `#e6e6f0` | 1 | sub 984 | 复选框行文字 | `var(--text)` |
| `#fff` | 1 | sub 1027 | 红底白字 | `var(--on-danger)` ⚠️ 新增 |
| `#fca5a5` | 1 | sub 1023 | 二次确认提示文字 | `var(--red-text)` ⚠️ 新增 |
| `#f8717a` | 1 | sub 1060 | 删除按钮文字 | `var(--red-text)` ⚠️ 新增 |
| `#3b82f6` | 1 | net 719 | 图表「下行」图例色块 | `var(--blue-strong)` ⚠️ 新增 |
| `#0f0f16` | 1 | net 716 | 图表画布底色 | `var(--bg)`（判断：见 §5） |

### 1.2 `rgb()` / `rgba()`（17 处）

| 颜色值 | 次数 | 位置 | 用途 | 对应变量 |
|---|---|---|---|---|
| `rgba(99,102,241,.18)` | 2 | net 384、settings 361 | 规则类型徽章底 / 设置页「当前路由器」tint | `var(--accent-soft)`；**settings 那处不在本次范围** |
| `rgba(99,102,241,.22)` | 2 | net 455/632 | 选中日志级别的底色 | `var(--accent-soft-2)` |
| `rgba(99,102,241,.20)` | 1 | net 968 | 选中页签底色 | `var(--accent-soft-2)` |
| `rgba(38,38,58,.55)` | 1 | net 491 | 日志行分隔线（`#26263a` 的 55% 透明） | `var(--border)` |
| `rgba(38,38,58,.9)` | 1 | net 764 | **canvas 网格线** | `cssVar('--border')` |
| `rgba(15,15,22,0)` | 1 | net 797 | canvas 渐变收口（画布底色的 0% 透明） | `withAlpha(cssVar('--bg'), 0)` |
| `rgb(34,197,94)` | 1 | net 810 | canvas 上行折线 | `cssVar('--green')` |
| `rgb(59,130,246)` | 1 | net 811 | canvas 下行折线 | `cssVar('--blue-strong')` |
| `rgba(34,197,94,.12)` | 1 | sub 189 | 订阅徽章底（开） | `var(--green-soft)` ⚠️ 新增 |
| `rgba(255,255,255,.04)` | 1 | sub 189 | 订阅徽章底（关） | `var(--card-hi)`（`.05`，视觉等价） |
| `rgba(34,197,94,.45)` | 1 | sub 190 | 订阅徽章描边（开） | `var(--green-border)` ⚠️ 新增 |
| `rgba(239,68,68,.08)` | 1 | sub 1022 | 二次确认框底 | `var(--red-soft)` ⚠️ 新增 |
| `rgba(248,113,122,.35)` | 1 | sub 1022 | 二次确认框描边 | `var(--red-border)` ⚠️ 新增 |
| `rgba(239,68,68,.14)` | 1 | sub 1060 | 删除按钮底（更醒目一档） | `var(--red-soft-2)` ⚠️ 新增 |
| `rgba(248,113,122,.45)` | 1 | sub 1060 | 删除按钮描边（更醒目一档） | `var(--red-border-2)` ⚠️ 新增 |

---

## 2. 映射原则（哪些能映射、哪些当初没有变量）

| 原色 | 判定 |
|---|---|
| `#15151d` | → `--card`（同名副本） |
| `#26263a` | → `--border`（`--border` 现为 `#2e2e42`，比原来的 1.23:1 亮一档，见 `style.css` 注释） |
| `#8a8aa0` / `#5a5a72` / `#6b7280` | → `--muted`（5.38:1，两个不达 AA 的灰一次修掉） |
| `#e6e6f0` | → `--text` |
| `#22c55e` | → `--green` |
| `#f59e0b` / `#fbbf24` | → `--amber`（统一到 `#fbbf24`，原来警告用 `#f59e0b`、星标用 `#fbbf24`） |
| `#ef4444` | → `--red` |
| `#6366f1` | → `--accent-base`（`style.css` 的约定：**不要直接用 `--accent`**，它会被原生注入覆盖） |
| `#c7d2fe` | → `--accent-text-2` |
| `#a5b4fc` | → `--accent-text` |
| `#60a5fa` / `#3b82f6` | **当时没有变量** → 经 lead 批准新增 `--blue` / `--blue-strong` |
| `#fca5a5` / `#f8717a` | **当时没有变量** → 新增 `--red-text` |
| `#fff` | **当时没有变量** → 新增 `--on-danger`（红底）/ `--on-accent`（强调色底） |
| 各种 `.12 / .45 / .08 / .14 / .35` 的透明度色 | **当时没有变量** → 新增 `--green-soft/-border`、`--red-soft/-border`、`--red-soft-2/-border-2` |

---

## 3. 新增的 11 个变量（已落 `style.css`）

```css
:root {
  --blue: #60a5fa;                          /* 下载量，与 --green 对称 */
  --blue-strong: #3b82f6;                   /* 图表下行线 / 图例，比 --blue 深一档 */
  --red-text: #fca5a5;                      /* 红底上的文字 */
  --on-accent: #fff;                        /* 强调色底白字（style.css 原 4 处硬编码） */
  --on-danger: #fff;                        /* 危险色底白字 */
  --green-soft: rgba(34, 197, 94, .12);     /* 订阅徽章「开」底色 */
  --green-border: rgba(34, 197, 94, .45);   /* 订阅徽章「开」描边 */
  --red-soft: rgba(239, 68, 68, .08);       /* 二次确认框底 */
  --red-border: rgba(248, 113, 122, .35);   /* 二次确认框描边 */
  --red-soft-2: rgba(239, 68, 68, .14);     /* 删除按钮底（更醒目） */
  --red-border-2: rgba(248, 113, 122, .45); /* 删除按钮描边（更醒目） */
}
```

**历史遗留说明**（已写进 `style.css` 注释）：`--red-soft` 用 `239,68,68`、
`--red-border` 用 `248,113,122`，两组的红色通道不一致（68 vs 122）。这是原代码就有的，
按原值搬过来没顺手统一，免得一次改两处观感。

**三主题覆盖**：

| 变量 | dark | amoled | soft | 是否覆盖 |
|---|---|---|---|---|
| `--blue` | `#60a5fa` | `#7db4ff` | `#7d9fd1` | ✅ amoled 提亮、soft 去饱和 |
| `--red-text` | `#fca5a5` | `#ffb3b3` | `#e8a0a0` | ✅ 同上 |
| 其余 9 个 | 默认值 | 沿用 | 沿用 | ❌ 沿用（与 `--green`/`--red`/`--amber` 一致：这三套主题本来就不覆盖语义色） |

---

## 4. 改动统计

| 文件 | 改前 hex | 改后 hex | 改前 rgb(a) | 改后 rgb(a) |
|---|---|---|---|---|
| `page-net.js` | 44 | 5（`cssVar` 兜底） | 9 | 0 |
| `page-sub.js` | 10 | 0 | 7 | 0 |
| `page-proxy.js` | 2 | 0 | 0 | 0 |
| `page-history.js` | 1 | 0 | 0 | 0 |
| `page-settings.js` | 0 | 0 | 1 | **1（未改，lead 收走了这个文件）** |
| `style.css`（`#fff`） | 4 | 0 | — | — |

**改法**：优先方案 A（内联 `style` 里写 `var(--x)`）。方案 B（提取 class）本次只在
`page-proxy.js` 用到——但那处是 a11y-builder 按钮化时顺手做的（星标颜色移到
`style.css` 的 `.node .fav` / `.node .fav.on`），不是我提的。

**为什么 canvas 那 5 处留兜底值**：canvas 的 `fillStyle` / `strokeStyle` **不认 `var()`**，
必须先解析成真实颜色。`page-net.js` 新增了 `cssVar(name, fallback)` 与 `withAlpha(color, a)`
两个 helper，在 `trafficDraw()` 里每帧解析一次 `--border` / `--muted` / `--bg` /
`--green` / `--blue-strong`。`fallback` 是给「CSS 没加载」这种极端情况兜底的，
**不是样式**，所以 `grep` 还会数到 5 处。

---

## 5. 对比度实测

脚本：`contrast.py`（WCAG 相对亮度，见 §8 复现）。判据：普通文字 4.5:1，
图形/UI 组件 3:1。

### 5.1 两个原本不达 AA 的灰

| 用途 | 原值 | 主题 | 原对比度 | 新值 | 新对比度 | 判定 |
|---|---|---|---|---|---|---|
| 日志时间戳 / canvas 刻度 | `#5a5a72` | dark | 2.71:1 | `var(--muted)` `#8a8aa0` | **5.38:1** | AA ✅ |
| 同上 | | amoled | 2.96:1 | `#8a8aa0` | **5.87:1** | AA ✅ |
| 同上 | | soft | 2.67:1 | `#87879b` | **5.07:1** | AA ✅ |
| 收藏星（未收藏） | `#6b7280` | dark | 3.75:1 | `var(--muted)` | **5.38:1** | AA ✅ |
| 同上 | | amoled | 4.10:1 | `#8a8aa0` | **5.87:1** | AA ✅ |
| 同上 | | soft | 3.69:1 | `#87879b` | **5.07:1** | AA ✅ |

（原值那两栏按各自主题的 `--card` 底算：`#15151d` / `#0a0a0a` / `#17171e`。）

### 5.2 新增变量 × 三主题

| 检查项 | dark | amoled | soft | 判定 |
|---|---|---|---|---|
| `--blue` 下载量 @card | 7.14 | 9.28 | 6.58 | AAA / AAA / AA ✅ |
| `--blue-strong` 图表下行 @bg | 5.37 | 5.71 | 5.15 | AA ✅ |
| `--green` 上传量（对照） | 7.97 | 8.69 | 7.83 | AAA ✅ |
| `--amber` 收藏星（对照） | 10.87 | 11.86 | 10.68 | AAA ✅ |
| `--red-text` @card | 9.56 | 11.64 | 8.46 | AAA ✅ |
| `--red-text` @`--red-soft` 叠底 | 8.91 | 10.98 | 7.85 | AAA ✅ |
| `--on-accent` @`--accent-strong` | 6.29 | 6.29 | 7.67 | AA / AA / AAA ✅ |
| `--on-danger` @`--red` | **3.76** | **3.76** | **3.76** | ❌ 见下 |
| `--red` 作**文字** @card | 4.82 | 5.26 | 4.74 | AA ✅ |
| `--muted` 次级文字 @card | 5.38 | 5.87 | 5.07 | AA ✅ |
| `--text` 正文 @card | 14.64 | 15.97 | 12.14 | AAA ✅ |

### 5.3 三主题图表 canvas 实测

| 主题 | 画布底 | 网格线 | 网格线对比度 | 刻度文字 | 刻度对比度 |
|---|---|---|---|---|---|
| dark | `#0a0a0f` | `#2e2e42` | 1.49:1 | `#8a8aa0` | 5.85:1 AA ✅ |
| amoled | `#000000` | `#1f1f1f` | 1.27:1 | `#8a8aa0` | 6.22:1 AA ✅ |
| soft | `#101016` | `#2a2a38` | 1.34:1 | `#87879b` | 5.39:1 AA ✅ |

**网格线结论**：网格线是装饰性参考线，**不达 WCAG 1.4.11 的 3:1**（改前 `rgba(38,38,58,.9)`
在 `#0f0f16` 上只有 1.25:1，改后 1.49:1，**没有变差，反而好一点**）。数据本身由
刻度文字承载（5.4~6.2:1，都过 AA），所以按「装饰」处理。
如果要求网格线也到 3:1，需要单独一支 `--chart-grid`（约 `#4a4a63` 量级），
但那样网格会比数据线还显眼，不建议。

### 5.4 红底白字 3.76:1 —— 未解决，需决策

`--on-danger` = `#fff` 在 `--red` = `#ef4444` 上是 **3.76:1**，作为 13px 普通文字
（`确认删除` 按钮）**不达 AA**。这是**历史遗留**：改前就是 `#fff` on `#ef4444`。
本次换变量没有让情况变差，但也没修好。要修需要一支更深的危险色，候选（实测）：

| 按钮底色 | 白字对比度 | 判定 |
|---|---|---|
| `#ef4444`（现状 `--red`） | 3.76:1 | 不达 AA |
| `#dc2626` | **4.83:1** | AA ✅ |
| `#b91c1c` | 6.47:1 | AA ✅ |

注意 `#dc2626` **不能**拿来当文字色（在 card 上只有 3.76:1），只能做按钮底。
建议新增 `--red-strong: #dc2626`（仅做实心危险按钮底），`--red` 继续用于文字/图标。
**未自行添加，等 lead 决定。**

---

## 6. 三主题截图检查

环境：headless Chrome 159.0.8154.112，390×844，`tools/mock-server.py` 同款 mock
（另加了 `/logs`、`/traffic` 的 WebSocket，否则日志面板和图表是空的），
3 主题 × 6 视图共 18 张改前 + 18 张改后，逐张 `read_image` 看过。

| 检查点 | 结论 |
|---|---|
| 深色主题下有色块消失吗 | 没有。日志面板底（`--card`）、页签底、徽章底都还在 |
| 纯黑主题下网格线还看得见吗 | 看得见。`--border` 在 amoled 是 `#1f1f1f`，对比 1.27:1，比改前的 `rgba(38,38,58,.9)`（1.29:1）略降但肉眼无差；**画布底从 `#0f0f16` 变成 `#000`，纯黑主题下图表不再是「一块比卡片亮的灰底」** |
| 柔和主题下文字刺眼吗 | 不刺眼。时间戳从 `#5a5a72` 提到 `--muted #87879b`，5.39:1，是「能读但不抢眼」的层级 |
| 图表渐变收口 | `withAlpha(--bg, 0)` 生效，没有出现「渐变尾巴透出一块深灰」 |
| 订阅徽章（开/关） | 开 = `--green-soft` 底 + `--green-border` 描边 + `--green` 文字；关 = `--card-hi` 底 + `--border` 描边 + `--muted` 文字。amoled 纯黑上依然分得清 |
| 删除按钮 / 二次确认框 | 删除按钮 `--red-soft-2`/`--red-border-2`（更醒目），二次确认框 `--red-soft`/`--red-border`（更淡），**两档差异保住了** |
| 收藏星 | 已收藏 `--amber`、未收藏 `--muted`（规则在 `style.css` `.node .fav*`） |

截图产物（本机 `/tmp/ocshot/shots/`）：`before-*.png` / `after-*.png` 各 18 张，
外加订阅页 fixture 三张（`subfix-*.png`，见 §8）。

> 注：截图期间 a11y-builder 在并发改同一批文件。13:22 那批 `after-*` 里状态页布局
> 一度被一个缺失的 `+` 撑坏（详见 `docs/COLOR_INVENTORY.md` 同批报告），
> 对方修好后重拍过。改前/改后两次截图用的 `style.css` 与 JS 快照不同源，
> **但颜色是唯一变量**：布局类差异来自并发改动，不在本清单范围。

---

## 7. 未改 / 遗留

| 项 | 位置 | 原因 |
|---|---|---|
| `rgba(99,102,241,.18)` | `page-settings.js:361` | 设置页「当前路由器」tint。lead 把这个文件收走了（正要跟 a11y 改动抢）。**一行改法**：→ `var(--accent-soft)` |
| 5 处十六进制 | `page-net.js:830-832/880-881` | canvas `cssVar()` 的兜底值，不是样式 |
| 红底白字 3.76:1 | `page-sub.js:1027` | 需要新变量 `--red-strong`（见 §5.4），等决策 |
| 网格线 < 3:1 | `page-net.js` canvas | 装饰性；要达到 3:1 得加 `--chart-grid`，会让网格比数据线显眼（见 §5.3） |
| `#fff` 在 `style.css` | 4 处 | 已改为 `var(--on-accent)` ✅（不是红底，语义是「强调色底白字」） |

---

## 8. 复现方法

```bash
cd /home/lsl/Projects/dsh_default_workspace/openclash-panel
W=app/src/main/assets/web

# 1) 计数（改前用 HEAD，改后用工作区）
for f in page-net.js page-sub.js page-proxy.js page-history.js page-settings.js; do
  printf '%-20s hex=%s rgba=%s\n' "$f" \
    "$(git show HEAD:$W/$f | grep -oP '#[0-9a-fA-F]{3,8}\b' | wc -l)" \
    "$(git show HEAD:$W/$f | grep -oP 'rgba?\([^)]*\)' | wc -l)"
done

# 2) 语法（注意：node --check 抓不到「跨行字符串拼接少一个 +」，
#    ASI 会把它解析成两条语句、退出码仍是 0，只能靠真实渲染验证）
for f in page-net.js page-sub.js page-proxy.js page-history.js page-settings.js; do
  node --check $W/$f || echo "FAIL $f"
done

# 3) 对比度
python3 /tmp/ocshot/contrast.py     # 脚本核心逻辑见下
```

对比度脚本核心（`contrast.py` 就是这几段拼起来的）：

```python
def lum(rgb):
    def ch(v):
        v /= 255.0
        return v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4
    r, g, b = rgb
    return 0.2126 * ch(r) + 0.7152 * ch(g) + 0.0722 * ch(b)

def contrast(fg, bg):                      # 都传 '#rrggbb' 或 'rgba(r,g,b,a)'
    f, b = rgba(fg), rgba(bg)
    if f[3] < 1:                           # 带 alpha 的先叠到不透明底上
        a, (br, bgc, bb) = f[3], b[:3]
        f = (f[0]*a + br*(1-a), f[1]*a + bgc*(1-a), f[2]*a + bb*(1-a))
    l1, l2 = lum(f[:3]), lum(b[:3])
    hi, lo = max(l1, l2), min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)
```

变量值从 `style.css` 的 `:root` / `[data-theme="amoled"]` / `[data-theme="soft"]`
三个块里解析（主题块优先），`var(--x)` 递归解一层。
