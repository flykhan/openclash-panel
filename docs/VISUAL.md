# 视觉改进报告

审查对象：`app/src/main/assets/web/style.css`（WebView 前端，深色主题）
审查依据：`docs/images/` 下 6 张截图 + 逐条读 CSS + 用 headless Chrome 实测计算样式与对比度
改动范围：**只改 `style.css`**，未触碰任何 `.js` / `.kt`

---

## 审查发现（按严重程度）

### 1. [P0] 主页最重要的动作没有任何视觉强调，和次要按钮完全同权重

- **现状**：`page-proxy.js:391-392` 里「全部测速」和「刷新」都是 `class="btn ghost"`；CSS 里 `.btn.ghost` 只有 `background: var(--card2)` 一个差别，所以 `proxy-groups.png` 顶部那两个块看起来一模一样。而历史页的「立即采样一次」用的是实心 accent（`page-history.js:491` 的 `class="btn"`）。
- **为什么是问题**：视觉层级的第一原则是「最重要的元素最抢眼」。同一行两个按钮权重相同，用户只能靠读文字分辨主次；而且同一个 App 里主按钮一会儿实心一会儿描边，跨页面也不一致。
- **改法**：用属性选择器把主页那个按钮提升成实心主按钮（JS 一行不动）：
  ```css
  .btn.ghost[data-act="test-all"] { background: var(--accent-strong); color: #fff; }
  .btn.ghost[data-act="test-all"]:active { background: var(--accent); }
  ```
- **预期效果**：主页顶部出现一个明确的实心主按钮，和「刷新」形成主次关系，与历史页对齐。
- **备注**：这是唯一一处**改了视觉语义**的改动。如果 reviewer 认为「全部测速」不该是主操作，删掉这两行即可回退，其余改动不受影响。

### 2. [P0] `--accent` 被当文字色用，对比度 4.06:1，不过 WCAG AA

- **现状**：`nav button.on`、`#pull-indicator.ready`、`.node.switching .sw` 都写的是 `color: var(--accent)`（#6366f1）。实测 #6366f1 在 `--card` 上 **4.06:1**、在导航条上 **4.27:1**。
- **为什么是问题**：WCAG AA 对正文要求 4.5:1。导航标签只有 11px、切节点状态只有 12px，都算小字，4.06 不过关。而且 JS 里同类场景（`page-net.js:956` 用 `#c7d2fe`、`page-net.js:372` 用 `#a5b4fc`）用的已经是浅色，CSS 这边反而用深色，两边不一致。
- **改法**：新增 `--accent-text: #a5b4fc`（9.11:1 @ card）和 `--accent-text-2: #c7d2fe`（9.82:1），把这三处文字/图标改指过去。
- **预期效果**：底部导航选中项、下拉刷新的「松手刷新」、切节点时的「切换中…」都更清楚，且和 JS 里的用法统一。

### 3. [P0] 实心主按钮白字对比度 4.47:1，差 0.03 不过 AA

- **现状**：`.btn` 是 `background: var(--accent)` + `color: #fff`，实测 **4.47:1**。
- **为什么是问题**：15px/600 不算 WCAG 的「大字」（大字要 ≥18.66px 粗体或 ≥24px），所以按 4.5:1 判，4.47 刚好不过。
- **改法**：新增 `--accent-strong: #4f46e5` 只给实心按钮当底色（白字 **6.29:1**）；`--accent` 保留给描边、渐变、tint。
- **预期效果**：主按钮颜色略深一档，白字明显更清楚。

### 4. [P1] 标题和卡片左边缘错位 2px

- **现状**：`header` 是 `padding: 12px 16px`，`main` 是 `padding: 12px 14px`。headless Chrome 实测：`header h1` left = **16.0**，`.card` left = **14.0**，对齐差 **2.0px**。`.hist-head` 里那个 `padding: 2px 2px 10px` 多出来的 2px，就是在手工补这个差。
- **为什么是问题**：整页的纵向对齐线全靠左边缘，差 2px 人说不出哪里不对，但看起来就是「没对齐」；这也是为什么历史页标题要单独打 2px 补丁。
- **改法**：`main` 改成 `padding: var(--space-3) var(--space-4)`（16px），`.hist-head` 的 2px 补丁去掉。
- **预期效果**：标题、卡片、历史页标题落在同一条 16px 线上。改后实测对齐差 **0.0px**。

### 5. [P1] 卡片之间的空隙比卡片内边距还小，分组边界模糊

- **现状**：`.card` 是 `padding: 14px; margin-bottom: 10px` —— 卡片之间的空隙（10px）**小于**卡片内部留白（14px）。
- **为什么是问题**：格式塔的接近律：元素之间的距离决定它们被感知成「一组」还是「各自独立」。空隙比内边距小，卡片看起来是贴在一起的一整块，不是一张张独立的卡。
- **改法**：`padding: var(--space-4)`（16px）、`margin-bottom: var(--space-3)`（12px），全部落到 4px 网格。
- **预期效果**：卡片之间的呼吸感拉开，一张张卡的边界清楚了。

### 6. [P1] 卡片与背景对比 1.09:1、描边 1.23:1，暗屏上卡片会「消失」

- **现状**：`--card #15151d` vs `--bg #0a0a0f` = **1.09:1**；`--border #26263a` vs `--card` = **1.23:1**。
- **为什么是问题**：深色主题里卡片全靠这一道 1px 描边撑着。1.23:1 在低亮度或廉价屏上基本看不见，整页会糊成一片黑。
- **改法**：`--border` 提到 `#2e2e42`（**1.37:1**）；再加 `--card-hi: rgba(255,255,255,.05)`，给卡片一道顶边内高光 `box-shadow: inset 0 1px 0 var(--card-hi)`。
- **预期效果**：卡片顶边有一道很淡的亮线，卡片「浮」起来了；即使描边看不出来，也能靠高光分出层次。

### 7. [P1] 输入框描边 1.13:1，看不出这是个可输入区域

- **现状**：`input` 是 `background: var(--card2) #1d1d28` + `border: 1px solid var(--border) #26263a`，对比 **1.13:1**。
- **为什么是问题**：WCAG 1.4.11 要求「识别 UI 组件所需的视觉信息」至少 3:1。1.13:1 意味着输入框和它所在的卡片几乎是同一个色块，用户不知道哪里能点。
- **改法**：新增 `--border-strong: #3d3d55`（vs card2 = **1.59:1**，比原来翻倍），输入框改用它；focus 时补 `box-shadow: 0 0 0 3px var(--accent-soft)` 的光圈。
- **预期效果**：输入框有明显边界，聚焦时有一圈淡紫光晕。
- **诚实说明**：1.59:1 仍不到 1.4.11 的 3:1。在 #1d1d28 的底上要做到 3:1 需要约 #68686x 那么亮的灰，会破坏暗色基调。这里取折中（翻倍），并靠 focus 光圈补足；要严格达标就得接受更亮的输入框描边。

### 8. [P2] 顶栏和底栏是两个不同的颜色

- **现状**：`header` 用 `rgba(10,10,15,.92)`，`nav` 用 `rgba(15,15,22,.96)`。
- **为什么是问题**：同一个 App 的上下两条「chrome」本该是同一种材质，两个值让底栏比顶栏略亮一点，说不出的不协调。
- **改法**：新增 `--chrome: rgba(11,11,17,.94)`，顶栏、底栏、下拉刷新指示器共用。
- **预期效果**：上下两条边是同一种质感。

### 9. [P2] 底部导航选中态只有颜色变化，没有形状指示

- **现状**：`nav button.on { color: var(--accent) }`，11px 标签，选中和未选中只差颜色。
- **为什么是问题**：只靠色相区分状态，色觉障碍用户和强光下都难分辨；11px 小标签变色也不够明显。
- **改法**：选中项顶部加一条 22×2px 的 accent 小横条（`::before`），文字颜色同时换成 `--accent-text`（对比度 4.27 → **9.84:1**）。
- **预期效果**：当前页签一眼可见，且不再只依赖颜色。

### 10. [P2] 弹窗遮罩太透，弹窗不够「弹窗」

- **现状**：`#oc-onboard` 遮罩 `rgba(5,5,10,.62)`；`.oc-card` 圆角 16px（全局 `--radius` 是 14px）、内边距 18px、阴影 `0 18px 48px rgba(0,0,0,.6)`。
- **为什么是问题**：遮罩只有 62% 不透明，背后的卡片还很清楚（见 `onboarding.png`），视觉上「没遮住」；黑色阴影在 #0a0a0f 的底上几乎不可见，弹窗没有浮起来的感觉。
- **改法**：遮罩提到 `--scrim: rgba(5,5,10,.78)`；弹窗内边距用 `--space-5`（20px，比普通卡片的 16px 大一圈，形成层次）；描边用 `--border-strong`；阴影加强成双层 `0 24px 64px rgba(0,0,0,.72), 0 2px 8px rgba(0,0,0,.5)`。
- **预期效果**：弹窗明显压在最上层，背后内容退成背景。

### 11. [P2] 字号层级太平，标题和正文只差 1.13 倍

- **现状**：全项目 8 个字号 10/11/12/13/14/15/17/19px。页面标题 17px、卡片标题 15px、正文 15px —— 17/15 = **1.13**。
- **为什么是问题**：常见的字号阶梯倍率是 1.2~1.5。1.13 意味着「标题」和「正文」在视觉上几乎一样大，全靠字重区分。
- **改法**：新增 `--fs-*` 变量；页面级标题（`header h1`、`.hist-title`、`.oc-title`）统一到 18px（18/15 = **1.2**，刚好落在推荐区间下沿）；`.hist-v` 从随手写的 19px 改成 20px（`page-net.js:690` 里同一种「大数字」用的就是 20px，原来两处不一致）。
- **预期效果**：页面标题和卡片标题分开了；同一类「大数字」在所有页面一样大。

### 12. [P2] 延迟数字没有等宽，数值变化会把列顶歪

- **现状**：`.node .sw`（延迟那一格）没有 `font-variant-numeric: tabular-nums`，而同一个文件里 `.hist-v`、`.hist-row .val` 都有。
- **为什么是问题**：42ms → 118ms 时比例数字宽度会变，右对齐的那一列会左右跳。
- **改法**：`.node .sw` 加 `font-variant-numeric: tabular-nums`。
- **预期效果**：测速刷新时数字列稳定不动。

### 13. [P2] 圆角有 6 个值却没有任何变量，改一处会漏

- **现状**：3 / 4 / 8 / 10 / 14 / 16px 六个值散在 13 处，只有卡片用了 `--radius`。
- **为什么是问题**：值本身其实已经是一个合理梯度（小元素 8 → 按钮/输入 10 → 卡片 14 → 弹窗 16），问题是没名字，下次想统一调圆角得满文件找。
- **改法**：固化成 `--radius-xs/sm/md/lg/xl`，值基本不动。
- **预期效果**：视觉上没变化，维护上不用猜。

### 14. [P3] 选中的节点行按下时没有任何反馈

- **现状**：`.node:active { background: var(--card2) }` 和 `.node.sel { background: var(--accent-soft) }` 权重相同（都是 0,2,0），后者写在后面，所以选中行按下时 `:active` 被盖掉。
- **改法**：补 `.node.sel:active { background: var(--accent-soft-2) }`。
- **预期效果**：点已选中的节点也有反馈。

### 15. [P3] ghost 按钮的按下反馈在深色底上几乎看不见

- **现状**：`.btn:active { opacity: .85 }`。ghost 按钮底色是 #1d1d28，降到 .85 后跟 #0a0a0f 的背景混，变化小到看不出来。全项目 **36 个**按钮是 ghost。
- **改法**：`.btn.ghost:active { background: var(--border) }`（#1d1d28 → #2e2e42，提亮一档）；主按钮 `:active` 改成 `--accent`（提亮）。
- **预期效果**：按下去有明确的「亮一下」。

### 16. [P3] 关闭按钮 28×28，低于最小点击区

- **现状**：`.oc-x` 是 28×28。
- **改法**：32×32。
- **预期效果**：引导弹窗的关闭按钮更好点。

### 17. [P3] toast 是纯黑 `rgba(0,0,0,.88)`，在 #0a0a0f 上几乎和背景同色

- **现状**：toast 底色比页面背景还黑，没有描边。
- **改法**：加 `border: 1px solid var(--border)`，圆角统一到 `--radius-md`。
- **预期效果**：toast 看起来是个浮层，而不是一块黑洞。

---

## 对任务描述里一条前提的修正

任务里写「`--muted` (#9a9ab0) 在 `--bg` (#0f0f17) 上的对比度够不够 AA」。**当前代码里的值不是这两个**：`--bg` 是 `#0a0a0f`、`--muted` 是 `#8a8aa0`。实测：

| 组合 | 对比度 | AA 正文 (4.5:1) |
|---|---|---|
| `--muted` on `--bg` | 5.85:1 | 通过 |
| `--muted` on `--card` | 5.38:1 | 通过 |
| `--muted` on `--card2` | 4.94:1 | 通过 |

**`--muted` 是达标的，不需要改。** 真正不达标的是 `--accent` 当文字色用（4.06:1），也就是上面第 2 条。

而且 `--muted` 也不能随便改：`page-net.js`（6 处）和 `page-sub.js`（2 处）里硬编码了 `#8a8aa0`，只改 CSS 会出现「同一个灰有两种值」。所以我在 `:root` 里留了注释，说明这批值要改就连 JS 一起改。

---

## 已落地的改动

| 文件 | 改了什么 | 行数 |
|---|---|---|
| `app/src/main/assets/web/style.css` | 新增 29 个设计变量；修正对比度、左右对齐、间距节奏、视觉层级、按下反馈 | **+181 / −87** |

净新增 94 行（主要是变量定义块和注释），其余约 90 行是「字面量 → 变量」的机械替换。

**改动范围严格限定在 `style.css`**：没碰任何 `.js` / `.kt` / `.html`。
注意工作区里同时有别的 agent 的未提交改动（`app.js`、`index.html`、`page-settings.js`、新增 `i18n.js`），那些不是我的，我没有动过。

---

## 改进前后对比

对照图（改前 | 改后，各 5 个视图，均 390×844）：

| 视图 | 对照图 |
|---|---|
| 代理页 | `/tmp/vd-shots/compare-proxy.png` |
| 代理页（展开节点） | `/tmp/vd-shots/compare-proxy-expand.png` |
| 状态页 | `/tmp/vd-shots/compare-net.png` |
| 设置页 | `/tmp/vd-shots/compare-settings.png` |
| 历史页 | `/tmp/vd-shots/compare-history.png` |

单张原图在 `/tmp/vd-shots/before/` 和 `/tmp/vd-shots/after/`（各 5 张）。
这些是 /tmp 下的临时产物，不在 git 里；重跑方法见文末「验证」。

**代理页的具体差异**（对着 `compare-proxy.png` 看）：

1. 「全部测速」从深色描边块变成实心靛蓝，和「刷新」分出主次 —— 这是整页最大的变化。
2. 卡片之间的空隙 10px → 12px、内边距 14px → 16px，卡片一张张分开了。
3. 卡片左边缘从 14px 挪到 16px，和「OC 面板」标题对齐（实测对齐差 2.0px → **0.0px**）。
4. 「OC 面板」从 17px 到 18px，和卡片标题（15px）拉开。
5. 底部导航「代理」从暗靛蓝（4.39:1）变成浅靛蓝（9.84:1），顶部多一条 22×2px 选中横条。
6. 卡片顶边多一道很淡的高光，暗屏上也能看出卡片边界。

**其他视图**：状态页/设置页/历史页都是「间距拉开 + 描边变清楚」的同类变化，没有结构性改动。历史页标题同样从 17px 到 18px，range 按钮（今天/7天/30天）的选中态文字从 `#c7d2fe` 走变量。

---

## 设计规范（新增的变量）

```css
:root {
  /* ── 沿用（值未变，JS 里有硬编码副本，不要单独改）── */
  --bg: #0a0a0f;
  --card: #15151d;
  --card2: #1d1d28;
  --text: #e6e6f0;
  --muted: #8a8aa0;        /* 5.38:1 @ card，够 AA */
  --accent: #6366f1;       /* 只用于填充和描边，不要当文字色（4.06:1） */
  --green: #22c55e;
  --red: #ef4444;

  /* ── 新增：颜色 ── */
  --amber: #fbbf24;                 /* 警告 / 偏慢，10.87:1 @ card */
  --accent-text: #a5b4fc;           /* accent 文字 / 图标，9.11:1 @ card */
  --accent-text-2: #c7d2fe;         /* 已铺 accent 底的文字，9.82:1 */
  --accent-strong: #4f46e5;         /* 实心主按钮底，白字 6.29:1 */
  --accent-light: #818cf8;          /* 渐变亮端 */
  --accent-soft: rgba(99,102,241,.15);    /* 选中行底 */
  --accent-soft-2: rgba(99,102,241,.20);  /* 选中 tab 底 */
  --border: #2e2e42;                /* 1.37:1 @ card（原 #26263a = 1.23:1） */
  --border-strong: #3d3d55;         /* 输入框 / 弹窗，1.59:1 @ card2 */
  --card-hi: rgba(255,255,255,.05); /* 卡片顶边高光 */
  --chrome: rgba(11,11,17,.94);     /* 顶栏 + 底栏 + 下拉指示器共用 */
  --scrim: rgba(5,5,10,.78);        /* 弹窗遮罩 */

  /* ── 新增：间距（4px 网格）── */
  --space-1: 4px;
  --space-2: 8px;
  --space-3: 12px;
  --space-4: 16px;
  --space-5: 20px;
  --space-6: 24px;

  /* ── 新增：圆角 ── */
  --radius-xs: 3px;
  --radius-sm: 8px;
  --radius-md: 10px;
  --radius-lg: 14px;   /* 原 --radius，改名 */
  --radius-xl: 16px;

  /* ── 新增：字号 ── */
  --fs-xs: 11px;
  --fs-sm: 12px;
  --fs-md: 13px;
  --fs-base: 14px;
  --fs-lg: 15px;
  --fs-xl: 18px;
  --fs-2xl: 20px;
}
```

一共 38 个变量（8 个沿用 + 29 个新增 + `--border` 改值，`--radius` 改名为 `--radius-lg`）。
新规则里全部走变量；已有规则里那些本来就用得一致的 12px/14px 字面量没有逐处替换（避免无意义的大 diff）。

---

## 没改的 / 建议后续做的

**这次改不了（在 JS 里，我不碰）**

1. **JS 里硬编码的颜色副本**：`#15151d` / `#26263a` / `#8a8aa0` / `#22c55e` / `#ef4444` / `#fbbf24` / `#60a5fa` / `#eab308` / `#f97316` / `#5a5a72` / `#6b7280` / `#a5b4fc` / `#c7d2fe` 在 `page-net.js` / `page-proxy.js` / `page-sub.js` 里共约 60 处。建议全换成 `var(--xxx)`，否则以后调色系要改两处、必然漂移。
2. **`#5a5a72`**（`page-net.js` 日志时间戳 + canvas 坐标轴）对比度只有 **2.71:1**，不过 AA。
3. **`#6b7280`**（`page-proxy.js` 的「超时」文字和未收藏星星）对比度 **3.75:1**，不过 AA。
4. **代理页顶部工具栏**是 JS 里写死的 `style="display:flex;gap:8px;margin-bottom:10px"`（`page-proxy.js:390`），gap 8px 和卡片间距 12px 不一致，纯 CSS 选择器改它太脆（要写 `[style*="gap:8px"]`）。建议给这个 div 一个 class。

**颜色语义漂移（这次只统一了 CSS 侧，JS 侧要一起收）**

5. **灰有 4 种**：`#e6e6f0`（正文）/ `#8a8aa0`（次要）/ `#6b7280`（超时、未收藏）/ `#5a5a72`（日志）。建议收敛成 3 档。
6. **琥珀/橙有 4 种**：`#fbbf24`（CSS 警告）/ `#eab308`（延迟 100-300ms）/ `#f59e0b`（状态页）/ `#f97316`（延迟 >300ms）。建议延迟只留一档「偏慢」。
7. **红有 3 种**：`#ef4444` / `#f8717a` / `#fca5a5`（后两个在 `page-sub.js`）。
8. **蓝有 2 种**：`#60a5fa`（下载）/ `#3b82f6`（状态页）。
9. **绿色语义重载**：既是「在线/成功」（`.dot.on`、`.node.switched`、设置页「当前」徽标），又是「上传流量」（历史页 1.83 GB）。建议上传/下载换中性色或青色，绿色只留给「状态正常」。
10. **「当前」的语义不统一**：策略组里选中的节点用 accent tint，设置页里「当前」路由器用绿色徽标。建议统一成 accent。

**布局 / 可点性（这次为了不动一屏内容量，没改）**

11. **节点行高 42.5px**（10px 上下 padding + 22.5px 行高），低于 Android 建议的 48dp。改法：`.node { padding: 12px var(--space-2) }`，代价是一屏少看到约 1 个节点。
12. **`.oc-x` 32px** 仍低于 44px。再大会顶歪弹窗标题，建议改成「44px 点击区 + 28px 视觉图标」。
13. **设置页的原生 checkbox 是个白色方块**（`settings.png` 里「自动切换到备用节点」右边），建议换成自定义样式的开关。

**未验证 / 有风险的地方**

14. **真机未验证**：真机 `AGQVVB2B21000212` 被 tester 占用，这次全部结论来自 headless Chrome。真机上的字体渲染、emoji 宽度、`backdrop-filter` 表现可能有差异。
15. **`inset` 阴影的兼容性**：卡片那道顶边高光用的是 `box-shadow: inset 0 1px 0`。国产 ROM 的老 WebView 如果不支持，卡片就退回原来的样子（只有描边），**不会更糟**，属于安全降级。
16. **`--border` 改值带来的 JS/CSS 不一致**：`page-net.js:456` 的日志面板、`page-net.js:955` 的图表网格线仍硬编码 `#26263a`，所以「日志」tab 里那个面板的描边会比其它卡片略暗一点点。肉眼几乎看不出来，但这是个已知的残留，建议按第 1 条一起收掉。

---

## 验证

### 构建

```
$ bash tools/build-check.sh
=== 构建 debug（clean + no-build-cache）===
判据1 退出码: 0
判据2 产物: 7.9M  md5=f6908037a74b6992 ✅
判据3 R 类打包: ✅ androidx/startup/R$string 在 dex 里

✅ 构建通过（debug）
```

### 改动范围

```
$ git diff --numstat app/src/main/assets/web/style.css
181     87      app/src/main/assets/web/style.css

$ git status --short          # 工作区里有别的 agent 的并发改动
 M app/src/main/assets/web/app.js            <- 别人的
 M app/src/main/assets/web/index.html        <- 别人的（接 i18n）
 M app/src/main/assets/web/page-settings.js  <- 别人的
 M app/src/main/assets/web/style.css         <- 我的
?? app/src/main/assets/web/i18n.js           <- 别人的（新增）
?? docs/VISUAL.md                            <- 我的
```

我经手的只有 `style.css`（+181/−87）和本报告。`app.js` / `index.html` /
`page-settings.js` / `i18n.js` 是其他 agent 在审查期间并发产生的，未触碰。

### CSS 静态检查

- 花括号配对：`{` 125 个 / `}` 125 个 ✅
- 变量引用完整性：脚本扫描所有 `var(--x)`，**未定义 0 个、定义了没用的 0 个** ✅

### 渲染验证（headless Chrome，390×844）

用 `tools/mock-server.py`（端口 8897）+ 静态服务器（端口 8896）跑真实页面，
**改前/改后用同一份 JS**（只替换 `style.css`），逐视图截图对比：

| 视图 | 横向溢出 | 结果 |
|---|---|---|
| proxy | 0 个元素溢出 | ✅ |
| net | 0 个元素溢出 | ✅ |
| history | 0 个元素溢出 | ✅ |
| settings | 0 个元素溢出 | ✅ |

上面这组是用截图当时的 JS 快照跑的（保证改前/改后唯一变量是 `style.css`）。
收尾时其他 agent 已经把 i18n 接进了 `index.html`，我又用**当前工作区的最新代码**
（含 `i18n.js`）把 proxy / net / history / settings / **sub** 五个视图重跑了一遍：
全部 0 溢出，`h1.left = card.left = 16.0`，`nav.on color = rgb(165,180,252)`，结论不变。

改前/改后的计算样式实测（`getComputedStyle`）：

| 指标 | 改前 | 改后 |
|---|---|---|
| `header h1` left vs `.card` left | 16.0 vs 14.0（差 **2.0px**） | 16.0 vs 16.0（差 **0.0px**） |
| `.card` padding / margin-bottom | 14px / 10px | 16px / 12px |
| `nav button.on` color | `rgb(99,102,241)` = 4.39:1 | `rgb(165,180,252)` = **9.84:1** |
| 主页 `.btn` background | `rgb(29,29,40)`（ghost） | `rgb(79,70,229)`（实心主按钮） |
| `input` 描边对比度 | 1.13:1 | 1.59:1 |
| 实心按钮白字对比度 | 4.47:1 | **6.29:1** |

**截图检查结论**（`read_image` 逐张看过 before/after 共 10 张 + 5 张对照图）：

- 5 个视图的布局都未被破坏：没有横向溢出、没有文字截断、没有元素重叠、卡片宽度一致。
- 代理页一屏能看到的卡片数从 6 张变成 6 张（间距变大导致第 6 张「自动选择」下移，但仍在屏内）；展开节点时「流媒体」卡片从「完整可见」变成「被底部导航遮住一半」——这是间距变大的预期结果，页面可滚动，不是布局错误。
- 状态页的连接卡片、设置页的四张卡片、历史页的警告卡片，内部结构均未变化，只是留白变大。
- 唯一需要 reviewer 拍板的是第 1 条（「全部测速」变成实心主按钮）。

### 复现方法

```bash
cd /home/lsl/Projects/dsh_default_workspace/openclash-panel
W=app/src/main/assets/web

# 1) mock server + 静态服务器
nohup python3 tools/mock-server.py 8897 > /tmp/mock-vd.log 2>&1 &
rm -rf /tmp/vd-site && cp -r $W /tmp/vd-site
cd /tmp/vd-site
cat > _shot.html <<'EOF'
<!DOCTYPE html><html><body><script>
var q = new URLSearchParams(location.search);
localStorage.setItem('oc_cfg_v1', JSON.stringify({
  host:'127.0.0.1', port:'8897', secret:'demo-secret',
  sshUser:'root', sshPort:'22', sshPassword:''
}));
location.href='http://127.0.0.1:8896/index.html?view=' + (q.get('v')||'proxy')
  + (q.get('expand') ? '&expand=1' : '');
</script></body></html>
EOF
nohup python3 -m http.server 8896 > /tmp/httpd-vd.log 2>&1 &

# 2) 改后截图
cp /home/lsl/Projects/dsh_default_workspace/openclash-panel/$W/style.css /tmp/vd-site/style.css
google-chrome --headless=new --no-sandbox --disable-gpu --hide-scrollbars \
  --user-data-dir=/tmp/chromeprof-vd --screenshot=/tmp/after.png \
  --window-size=390,844 --virtual-time-budget=9000 \
  "http://127.0.0.1:8896/_shot.html?v=proxy"

# 3) 改前截图（HEAD 里的原始 CSS，JS 不变）
cd /home/lsl/Projects/dsh_default_workspace/openclash-panel
git show HEAD:$W/style.css > /tmp/vd-site/style.css
# 再跑一次上面的 chrome 命令，输出到 /tmp/before.png

# 4) 用完停掉（按 PID，不要 pkill -f）
kill <mock-server 的 PID> <http.server 的 PID>
```
