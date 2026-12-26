# 无障碍（TalkBack）审计报告

> 审计对象：`app/src/main/assets/web/`（WebView 前端）
> 审计基线：`7ad75e7`（v1.4.0 之后的最后一个提交）
> 审计时间：2026-12-26
> 审计人：a11y-builder（子代理）
> 结论：**基线几乎为零**（全仓库 `aria-label` 1 处、`role=` 1 处、`aria-live` 0 处，
> 且那 1 处 `aria-label` 是写死的英文 `"close"`）。本次补齐后，
> **无头 Chrome 的 accessibility tree 里 0 个无名交互节点、0 个小于 44px 的触控目标**。
> **真机 TalkBack 未验证** —— 本环境没有 Android 设备，见 §9。

---

## 0. 一句话结论

| 指标 | 改前 | 改后 |
|---|---|---|
| `aria-label` | 1 | **33** |
| `role=` | 1 | **28**（按行）/ **29**（按出现次数） |
| `aria-live` | 0 | **11** |
| `aria-*` 属性总数 | 11 | **118** |
| 无名按钮 / 无名输入框（headless AX tree） | 未测（按代码审计为「大量」） | **0 / 0** |
| <44px 触控目标（headless 实测） | 未测 | **0** |
| `node --check` | — | 8/8 通过 |
| `tools/build-check.sh` | — | ✅ 通过（8.0M，R 类打包正常） |

> 计数口径：`aria-label` / `role=` / `aria-live` 用任务给的
> `grep -c "…" app/src/main/assets/web/*.js`（按**行**）统计，
> 括号里另给按**出现次数**（`grep -o | wc -l`）的数字。
> **注意**：这两种口径都会把**注释里提到的** `role=` 也算进去
> （例如 `page-net.js` 里解释「为什么用 group 不用 radiogroup」的注释）。
> 所以「28」不等于「28 个真实属性」，只是可复跑的口径。

---

## 1. 验证方法（可复跑）

### 1.1 语法

```bash
cd app/src/main/assets/web
for f in *.js; do node --check "$f" || echo "FAIL $f"; done
```

> ⚠️ **`node --check` 抓不到「字符串拼接少一个 `+`」**。
> `node --check` 只查语法，而 `'a'\n'b'` 会被 ASI 解析成两条合法语句，退出码 0。
> 本次就真实踩到过（`netTabBar()` 里 `aria-controls` 那行少了 `+`，
> 导致状态页 4 个 `<button>` 全部没闭合、整页布局塌掉）。
> 补了一个启发式检查：扫描「上一行以引号结尾、下一行以引号开头」的行对。
> **最终判据仍然只能是真实渲染**（见 1.3）。

### 1.2 静态计数

```bash
cd app/src/main/assets/web
grep -o "aria-label" *.js | wc -l
grep -o "role="      *.js | wc -l
grep -o "aria-live"  *.js | wc -l
```

期望值（按出现次数）：`aria-label` **33**、`role=` **29**、`aria-live` **11**。

### 1.3 无头 Chrome + Accessibility Tree（本次实际用的）

```bash
# 1) mock 数据 + 静态站
cd <repo>
setsid nohup python3 tools/mock-server.py 8878 > /tmp/mock-a11y.log 2>&1 < /dev/null &
rm -rf /tmp/a11y-site && cp -r app/src/main/assets/web /tmp/a11y-site
cd /tmp/a11y-site && setsid nohup python3 -m http.server 8879 --bind 127.0.0.1 > /tmp/httpd-a11y.log 2>&1 < /dev/null &

# 2) Chrome
google-chrome --headless=new --remote-debugging-port=9222 \
  --user-data-dir=/tmp/chrome-a11y --no-first-run --disable-gpu about:blank

# 3) CDP 脚本（本报告用的两个）
python3 /tmp/a11y-final.py    # 所有视图 + 展开态：无名节点 / 小触控区 / role 统计
python3 /tmp/a11y-ax.py       # Accessibility.getFullAXTree：交互节点空名称
```

`Accessibility.getFullAXTree` 的结果（只列 `ignored: false` 的交互角色）：

| 视图 | button | textbox | searchbox | checkbox | radio | combobox | **空名称** |
|---|---|---|---|---|---|---|---|
| 代理页（展开 1 组） | 19 | 0 | 0 | 0 | 0 | 0 | **0** |
| 节点面板（打开） | 43 | 0 | 1 | 0 | 0 | 0 | **0** |
| 设置页（6 组全展开 + 导入导出展开） | 21 | 7 | 0 | 2 | 7 | 2 | **0** |
| 订阅页（新增表单 + SSH 卡展开） | 8 | 3 | 0 | 0 | 0 | 0 | **0** |
| 状态页 × 4 个 tab | — | — | — | — | — | — | **0** |

**注意**：`node --check` 通过 ≠ 渲染正确。上表是本次唯一的「真渲染」判据。

### 1.4 构建

```bash
bash tools/build-check.sh     # 三判据：退出码 / 产物存在 / R 类打包
```

---

## 2. 问题清单（审计发现，逐项）

分类统计：**共 57 项**（A 名称 8 / B label 关联 7 / C 状态播报 9 / D 语义与 role 8 /
E 焦点管理 8 / F 触控区域 12 / G 对比度 2 / H 危险操作 3）。

> 计数口径：表里每一行算 1 项。B1 一行覆盖设置页 11 个 label、B6/B7 各覆盖 3 个，
> 按「一类问题」计 1 项；如果要按「逐个元素」算，B 类是 20 项、总数是 70 项。

### A. 可访问名称缺失或错误（8 项，全部已修）

| # | 位置 | 问题 | 修法 |
|---|---|---|---|
| A1 | `page-proxy.js` 节点行 `.fav` | `<span>` 里只有 `☆`/`★`，TalkBack 读「星号」 | 改 `<button>` + `aria-label="收藏/取消收藏 <节点名>"` + `aria-pressed` |
| A2 | `app.js` 面板 `.np-fav` | 同上 | 同上 |
| A3 | `page-proxy.js` 组头 `.group-test` | `<span>` 里只有 `⚡`，无 role 无名称 | 改 `<button>` + `aria-label="测全组延迟"`；忙时 `disabled` |
| A4 | `app.js` 面板关闭 `.np-x` | `aria-label="close"` 写死英文 | 走 `tf('common.close','关闭')` |
| A5 | `onboarding.js` 引导层 `.oc-x` | 只有 `title`，无 `aria-label` | 加 `aria-label` + `type="button"` |
| A6 | `app.js` `#node-bar` | 按钮名 = 内部文字「香港 01 12ms ▾」，读出来是「下箭头」 | 加 `aria-label="当前节点 X，延迟 Y。打开节点选择面板"`；`▾` `aria-hidden` |
| A7 | 代理页面板 ▶ / ✓、面板 ✓、引导层步骤点、导航图标、状态页 tab 图标 | 装饰字形被读出来 | 全部 `aria-hidden="true"` |
| A8 | `app.js` 导航栏当前页 | 只靠 `.on` 的颜色/下划线 | 加 `aria-current="page"` |

### B. 输入框没有关联 label（7 项，全部已修）

| # | 位置 | 问题 | 修法 |
|---|---|---|---|
| B1 | `page-settings.js` 11 个 `<label>` | 只挨着写，没有 `for`，输入框读出来是「编辑框」 | 补 `for`：`f-export-pass` `f-import-json` `f-import-pass` `f-backend` `f-name` `f-host` `f-port` `f-secret` `f-sshuser` `f-sshport` `f-sshpass` |
| B2 | `page-settings.js` `#f-lang` | 上面是 `<div>` 标题，select 没有名称 | 加 `aria-label` |
| B3 | `page-settings.js` `#diag-text` | readonly textarea 无名称 | 加 `aria-label` |
| B4 | `app.js` `#np-search` | 只有 placeholder（一输入就没了） | 加 `aria-label` |
| B5 | `page-net.js` `#rule-q` | 同上 | 加 `aria-label` |
| B6 | `page-sub.js` SSH 卡 3 个 label | 无 `for` | 补 `for`；密码框加 `aria-describedby` 指向用途说明 |
| B7 | `page-sub.js` `field()` 3 个 label | 无 `for` | 补 `for` |

### C. 状态变化没有 aria-live（9 项，全部已修）

| # | 位置 | 问题 | 修法 |
|---|---|---|---|
| C1 | `app.js` `switchNode()` | 「切换中 → 已生效 ✓」只改 DOM 文字，读屏不读 | 新增 `#sr-status`（polite）/ `#sr-alert`（assertive）两个 live region；成功/进行中 `polite`，失败 `assertive` |
| C2 | `#toast` | 只是 opacity 淡入，不是 live region | 启动时设 `role="status" aria-live="polite"` |
| C3 | `page-net.js` `#conn-status` | 每 3 秒变的连接数 | `role="status" aria-live="polite"` |
| C4 | `page-net.js` `#rule-status` | 规则匹配数 | 同上 |
| C5 | `page-net.js` `#log-status` | 已连接 / 重连中 / 已断开 | 同上 |
| C6 | `page-net.js` `#tr-status` | 流量连接状态 | 同上 |
| C7 | `page-sub.js` 用量提示 | 异步查回来的用量 | `role="status" aria-live="polite"` |
| C8 | `page-sub.js` 删除二次确认 | 确认框突然出现，读屏不知道 | `role="alert"`（assertive） |
| C8b | `onboarding.js` 第 3 步 | 连接中 / 成功 / 失败 | 中/成功 `role="status"`，失败 `role="alert"` |

### D. 交互元素没有 role / 语义（8 项，全部已修）

| # | 位置 | 问题 | 修法 |
|---|---|---|---|
| D1 | `page-proxy.js` 组头 `.group` | `<div>` 加 click，读屏不可见 | 内加真实 `<button class="group-main">`（`aria-expanded` + `aria-controls`）；⚡ 变兄弟按钮；▶ `aria-hidden` |
| D2 | `page-proxy.js` 节点行 `.node` | `<div>` 加 click | 行内「点名字切节点」改 `<button class="nm">` + `aria-current` |
| D3 | `app.js` 面板 `.np-node` | 同上 | `.np-nm` 改 `<button>` + `aria-current` |
| D4 | `page-proxy.js` `.delay` | `<span>` 加 click（点了测速） | 改 `<button>` + `aria-label="测 X 的延迟，当前 Y"` |
| D5 | `page-settings.js` 主题 / 按钮风格 | 三个/四个 `<button>` 平铺，读屏不知道是单选 | `role="radiogroup"` + `role="radio"` + `aria-checked` + 漫游 tabindex + 方向键 |
| D6 | `page-net.js` 四个页签 | 同上 | `role="tablist"` + `role="tab"` + `aria-selected` + `aria-controls`；内容包 `role="tabpanel"` |
| D7 | `page-net.js` 日志级别 | 同上 | `role="group"` + `aria-pressed`（**刻意不用 radiogroup**，见 §7） |
| D8 | `onboarding.js` 引导层 | 遮罩层没有 dialog 语义 | `role="dialog" aria-modal="true" aria-label="首次使用引导"` |

### E. 焦点管理（8 项，全部已修）

| # | 位置 | 问题 | 修法 |
|---|---|---|---|
| E1 | 节点面板 | 没有 Esc 关闭 | `keydown` 监听，Esc 关闭 |
| E2 | 节点面板 | 没有焦点陷阱，Tab 会跑到遮罩后面的页面 | 模态内 Tab 循环 |
| E3 | 节点面板 | dialog 没有名字 | `aria-labelledby="np-title"` |
| E4 | 节点面板 | 关闭后焦点回退到 `body`（编程式打开时） | 兜底回 `#node-bar` |
| E5 | 引导层 | 打开不移焦点、关闭不还原、无 Esc、无陷阱 | 全部补上 |
| E5b | 切底部 tab | 导航按钮被 `render()` 重建，焦点掉到 body | 切页后聚焦 `<main tabindex="-1">` |
| E5c | 代理页展开/折叠组 | `reload()` 重建组头，焦点丢失 | 折叠后焦点回到新组头 |
| E5d | 日志级别切换 | 工具条 `innerHTML` 重建，焦点丢失 | 焦点落到新的「已选中」按钮 |

### F. 触控区域 < 44px（12 类，全部已修）

| # | 元素 | 改前 | 改后 |
|---|---|---|---|
| F1 | `.fav` 星标 | ≈24×20 | **44×44** |
| F2 | `.delay` 延迟 | 38×16 | **44×44** |
| F3 | `.group-test` ⚡ | ≈26×18 | **44×44** |
| F4 | `.np-fav` 面板星标 | ≈20×20 | **44×44** |
| F5 | `.np-x` 面板关闭 | 32×32 | **44×44** |
| F6 | `.oc-x` 引导关闭 | 32×32 | **44×44** |
| F7 | `#node-bar` 节点条 | ≈30px 高 | **44px** |
| F8 | `.np-node` / `.node` 行 | ≈40px | **min-height 44** |
| F9 | `.seg button` | ≈36px | **44px** |
| F10 | 连接页「断开」、日志页「暂停/清空/重连」、订阅页「刷新/新增」、设置页路由器卡小按钮 | 28–39px | **44px**（`.btn { min-height: 44px }` 全局兜底） |
| F11 | `[data-net-tab]` / `[data-log-level]` | 39px | **44px** |
| F12 | 设置页两个 checkbox 行 | 22px 高 | 行 **min-height 44**（checkbox 本体仍 22px，见 §7） |

> 全部用 `min-height` / `min-width` + 透明 padding 撑开，**没有加边框、没有改内联 padding**，
> 视觉尺寸基本不变。

### G. 颜色对比度（2 项）

| # | 位置 | 问题 | 修法 |
|---|---|---|---|
| G1 | `.fav` 未收藏色 `#6b7280` | 对 `--card` 只有 **3.78:1**，不过 AA 文本 4.5:1 | 改 `var(--muted)`（**5.38:1**） |
| G2 | 延迟状态色 | 复核：`--green` **7.96:1**、`--amber` **10.87:1**、`--red` **4.85:1** | 均过 AA，不改 |

### H. 危险操作没有后果说明（3 项，全部已修）

| # | 位置 | 修法 |
|---|---|---|
| H1 | 状态页「断开全部」 | `aria-describedby="conn-killall-desc"` → 隐藏说明「立刻断开…不可撤销」 |
| H2 | 设置页「清除全部配置」 | `aria-describedby="clear-all-desc"` → 隐藏说明 |
| H3 | 订阅页「删除」 | `aria-describedby="ps-del-desc-N"` → 隐藏说明 |

---

## 3. 已修清单（按影响排序，对应任务卡的 10 条）

1. **节点行的星标按钮**（`☆`/`★`）—— 代理页 + 面板两处，全部按钮化 + 带节点名 + `aria-pressed`。
   AX tree 实测名称：`收藏 🇭🇰 香港 01`，属性 `pressed: false`。
2. **组头的 ⚡ 和 ▶** —— ⚡ 按钮化 + `aria-label="测全组延迟"`；▶ `aria-hidden`；
   组头本身补 `aria-expanded` / `aria-controls`（AX tree 实测 `expanded: true, controls: pg-nodes-0`）。
3. **节点条 `#node-bar`** —— 原来只有 `aria-haspopup="dialog"`，**不够**：
   补 `aria-label`（当前节点 + 延迟 + 动作）、`aria-controls="node-panel"`、`aria-expanded`。
   AX tree 实测 `hasPopup: dialog, expanded: true/false` 随面板开关变化。
4. **面板的 ✕ 关闭按钮** —— 本地化 `aria-label` + 44×44。
5. **切换状态提示** —— 新增 `#sr-status` / `#sr-alert`，`switchNode()` 三处播报；
   `#toast` 加 `role="status"`。
6. **设置页折叠组头** —— 原本 `aria-expanded` + `aria-controls` **已经是对的**，
   6/6 全部匹配（实测），本次只补了折叠后焦点回组头。
7. **搜索框** —— 面板 `#np-search`、规则页 `#rule-q` 都补了 `aria-label`。
8. **主题 / 按钮风格选择器** —— `role="radiogroup"` + `role="radio"` + `aria-checked`
   + 漫游 tabindex + 方向键。AX tree 实测 2 个 radiogroup、7 个 radio。
9. **连接页「断开全部」** —— `aria-describedby` 说明后果。
10. **日志页日志级别筛选** —— `role="group"` + `aria-pressed`（见 §7 的取舍）。

额外补的：状态页 tablist/tabpanel、流量 canvas 的 `role="img"`、导航 `aria-current`、
引导层 dialog 语义与焦点、切 tab 焦点、`:focus-visible` 焦点环。

---

## 4. 触控区域 ≥44px 清单（headless 实测）

对每个视图枚举 `button / [role=button] / [role=tab] / [role=radio] / a[href]`，
过滤掉 `width===0 && height===0`（不可见）后，统计 `width < 44 || height < 44`：

```
代理页（展开 1 组）  0
节点面板            0
状态页 × 4 tab      0
设置页（全展开）    0
订阅页（表单展开）  0
```

---

## 5. 焦点管理（面板）

| 时机 | 行为 | 验证 |
|---|---|---|
| 打开 | 焦点移到搜索框 `#np-search` | AX/DOM 实测 `document.activeElement.id === 'np-search'` |
| 关闭 | 焦点回 `#node-bar`（`lastFocus` 失效时兜底） | 实测 Esc 关闭后 `#node-bar` 获得焦点 |
| Esc | 关闭面板 | 实测 `keydown Escape` 后面板消失 |
| Tab | 焦点在面板内循环（含 Shift+Tab） | 代码实现，未做自动化断言 |
| 语义 | `role="dialog" aria-modal="true" aria-labelledby="np-title"` | AX tree 实测 `dialog`，name = 「选择节点」 |

引导层同理（打开聚焦第一个按钮、关闭还原、Esc、Tab 陷阱）。

---

## 6. 缺失的 i18n key（未改 `i18n.js`，全部用 `tf(key, 中文兜底)` 兜住）

本轮新增的 `aria-label` / 播报文案有 **17 个 key** 在 `i18n.js` 里不存在。
按约定没有改 `i18n.js`，而是用 `tf()`：key 存在就走翻译，不存在就用中文兜底。
**key 补上之后自动变成翻译，不用再改代码。**

| # | key | 中文兜底 | 用在哪 |
|---|---|---|---|
| 1 | `common.close` | 关闭 | 节点面板 ✕ |
| 2 | `proxy.nodeBarLabel` | 当前节点 {0}，延迟 {1}。打开节点选择面板 | 节点条 aria-label |
| 3 | `proxy.nodeBarEmpty` | 还没配置路由器。打开节点选择面板 | 节点条（未配置） |
| 4 | `proxy.switchingTo` | 正在切换到 {0} | 切节点播报 |
| 5 | `proxy.switchedTo` | 已切换到 {0} | 切节点播报 |
| 6 | `proxy.panelOpened` | 节点选择面板已打开 | 面板播报 |
| 7 | `proxy.panelClosed` | 节点选择面板已关闭 | 面板播报 |
| 8 | `proxy.testNodeDelay` | 测 {0} 的延迟，当前 {1} | 延迟按钮 aria-label |
| 9 | `proxy.currentNode` | （当前节点） | 选中节点的隐藏文字 |
| 10 | `net.tabs` | 状态页视图 | tablist aria-label |
| 11 | `net.killAllDesc` | 立刻断开当前所有活动连接…不可撤销 | 断开全部 aria-describedby |
| 12 | `net.levelFilter` | 日志级别筛选 | 日志级别组 aria-label |
| 13 | `net.logList` | 实时日志 | 日志列表 aria-label |
| 14 | `net.trafficChart` | 实时流量折线图… | 流量 canvas aria-label |
| 15 | `settings.clearAllDesc` | 删除本机保存的全部路由器配置… | 清除全部 aria-describedby |
| 16 | `sub.delDesc` | 删除这条订阅本身…不可撤销 | 订阅删除 aria-describedby |
| 17 | `onboarding.dialog` | 首次使用引导 | 引导层 dialog aria-label |

> `proxy.testGroup`（测全组延迟）**已存在**，直接复用。

---

## 7. 没修 / 刻意不修的，以及为什么

| # | 项 | 为什么不做 |
|---|---|---|
| 1 | 日志列表 `#log-list` 用 `role="log"` 但 **`aria-live="off"`** | 日志每秒刷很多行，开 live 会让读屏一路被打断。语义上它是日志（`role="log"`），状态变化走 `#log-status`。 |
| 2 | 下拉刷新指示器 `#pull-indicator` 不加 live | 手势过程中的中间态（下拉/松手/刷新中），播报会非常吵；刷新结果已由 toast（现在有 `role="status"`）覆盖。 |
| 3 | `page-history.js` 一行没改 | 页面已下线（`LEGACY_VIEW` 把 `history` 重定向到 `net`），脚本不随 `index.html` 加载。改了也没有运行时效果。 |
| 4 | 节点行整行仍是 `<div>`（点空白处也能切节点） | 行内有「收藏」「延迟」两个按钮，整行做 `<button>` 会**嵌套按钮**（非法），而且 `role="button"` 会把所有子元素变成 presentational —— 收藏按钮会从无障碍树里消失。可访问路径是行内的 `.nm` 按钮。 |
| 5 | 设置页 checkbox 本体仍是 22×22 | 外层 `<label>` 行已 `min-height: 44px` 且整行可点（label 关联 input）。把 checkbox 本体放大到 44 会明显改变视觉。**如果真机测试发现 TalkBack 焦点框太小，下一版再调。** |
| 6 | 状态页四个页签用 `role="tab"`，但**没有做方向键漫游** | 页签点击会整页 `render()`（`setNetTab` → `render`），方向键做了也接不住焦点。当前是「4 个可 Tab 的 tab」，功能完整，只是不符合 WAI-ARIA 的完整 tab 模式。 |
| 7 | 日志级别用 `role="group" + aria-pressed` 而不是 `radiogroup` | 同上：radio 要求方向键漫游，而这里点一下整块工具条会 `innerHTML` 重绘。`aria-pressed` 读屏会念「已按下 / 未按下」，语义够用且不会半残。 |
| 8 | 节点名按钮上的 `aria-current="true"` | 已加，但 **Chrome 的 `getFullAXTree` 不暴露这个属性**（实测 `properties` 里没有 `current`）。所以额外在按钮里塞了一个 `.sr-only` 的「（当前节点）」文字，保证一定读得到。 |
| 9 | 主题/按钮风格选择器切主题后**不重绘** | 这是既有设计（切主题只改 `<html>` 的 attribute，避免清掉用户正在填的表单）。所以 `aria-checked` 是 JS 手动同步的（`bindSeg`），已实测生效。 |
| 10 | 下拉刷新 / 面板打开时的滚动锁 | 与无障碍无关，未动。 |

---

## 8. 与并发改动的协调（重要）

本次改动期间，**同一批文件还有另外两个 agent 在改**：

- `color-migrator`：把硬编码颜色换成 CSS 变量（`app.js` / `page-net.js` / `page-proxy.js` / `page-settings.js` / `page-sub.js` / `style.css`）
- `coder-autoroute`：加「自动选路」（`page-settings.js` + `.kt` + `build.gradle.kts`）

协调方式：双方都只用 `apply_patch` / `edit` 做局部替换，不用 `write` 整文件重写；
每次改前重读目标区域。

**事故与结果**：

1. `color-migrator` 在 13:12 对 `page-net.js` 用过一次 `sed -i`（整文件重写）。
   事后核对，我的 a11y 标记没有被抹掉。
2. 我引入过一个 **`node --check` 抓不到的 bug**：`netTabBar()` 里
   `+ ' aria-controls="net-panel"'` 后面漏了 `+`，ASI 把它拆成两条语句，
   导致状态页 4 个 `<button>` 全部没闭合、整页布局塌掉。
   `color-migrator` 截图发现并通报，已修复（见 §1.1）。
3. 收口时逐个 `grep` 复核：**我的 18 个关键标记全部在位**，
   `color-migrator` 的 11 个新颜色变量也全部在位。**没有发现被抹掉的改动。**

> `page-settings.js` 后来被 `coder-autoroute` 连同它的 auto-route 改动一起提交了
> （提交 `fec75a5`），所以我的设置页 a11y 改动现在在 HEAD 里；
> 其余文件仍未提交。本报告的所有「改前」计数都以 `7ad75e7` 为基线。

---

## 9. 没有验证的（诚实清单）

1. **真机 TalkBack 未验证。** 本环境没有 Android 设备 / 模拟器，
   所有结论来自：代码审计 + 无头 Chrome 的 accessibility tree + DOM 几何测量。
   无头 Chrome 的 AX tree 与 Android WebView → TalkBack 的映射**不完全等价**，
   以下项目只能真机确认：
   - 各 aria-label 的实际朗读顺序与停顿
   - `aria-pressed` / `aria-expanded` 在 TalkBack 里的具体措辞
   - `aria-current` 是否被朗读（已在 §7.8 用隐藏文字兜底）
   - live region 的实际打断行为（`polite` vs `assertive`）
   - 44px 触控区在真机上的实际点击成功率
2. **Tab 焦点陷阱没有自动化断言**，只做了代码实现 + 手工逻辑检查。
3. **`Esc` 关闭在真机上**依赖 WebView 把物理返回键映射成 `keydown Escape`。
   部分国产 ROM 可能不映射。**建议下一版加 `onbackpressed` / `popstate` 兜底。**
4. **Android WebView 版本差异**：`.sr-only` 用了 `clip-path: inset(50%)`（带 `clip` 兜底）、
   `inert` 用了 `visibility` 兜底，都是按老 WebView 兼容写的，但没有逐版本实测。
5. **`page-history.js` 完全没测**（页面已下线，未加载）。
6. **无障碍测试没有进 CI**：`/tmp/a11y-final.py` 是本次临时脚本，没有落到仓库里。
   建议下一版把它固化成 `tools/a11y-check.py` 并接进 `build-check.sh`。

---

## 10. 复跑命令汇总

```bash
cd <repo>

# 1. 语法（注意：抓不到「少一个 +」）
cd app/src/main/assets/web && for f in *.js; do node --check "$f" || echo "FAIL $f"; done

# 2. 静态计数
grep -o "aria-label" *.js | wc -l     # 期望 33
grep -o "role="      *.js | wc -l     # 期望 29
grep -o "aria-live"  *.js | wc -l     # 期望 11

# 3. 缺加号启发式检查
node /tmp/asi-check.js app.js page-proxy.js page-net.js page-settings.js page-sub.js onboarding.js

# 4. headless AX tree（需要 mock server + 静态站 + Chrome，见 §1.3）
python3 /tmp/a11y-final.py    # 期望：所有视图 unnamed=0 / small=0 / axEmpty=[]
python3 /tmp/a11y-ax.py       # 期望：所有视图 empty_name_count=0

# 5. 交互冒烟（点一遍主要路径，收集 JS 异常）
python3 /tmp/a11y-smoke.py    # 期望：errors=[]

# 6. 构建
cd <repo> && bash tools/build-check.sh
```
