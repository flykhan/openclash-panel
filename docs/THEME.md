# 主题与按钮风格系统

改动范围：`style.css`（主要）、`index.html`（首帧内联脚本）、`app.js`（读写 API）、`page-settings.js`（外观卡片）。
**没有改任何 `.kt` 文件**，包括 `MainActivity.injectThemeColors()` —— 它和主题系统的冲突是在 CSS 层解的，见 §2。

基线：`docs/VISUAL.md` 的 29 个设计令牌 + `docs/UI_RESEARCH.md` 的调研结论。

---

## 1. 三套主题

切换方式：`<html data-theme="dark|amoled|soft">`。`dark` 是默认，也是 `data-theme` 缺失/非法时的兜底。

### 色值差异

| 令牌 | dark | amoled | soft |
|---|---|---|---|
| `--bg` | `#0a0a0f` | `#000000` | `#101016` |
| `--card` | `#15151d` | `#0a0a0a` | `#17171e` |
| `--card2` | `#1d1d28` | `#141414` | `#1e1e27` |
| `--text` | `#e6e6f0` | `#e6e6f0` | `#d4d4e0` |
| `--muted` | `#8a8aa0` | `#8a8aa0` | `#87879b` |
| `--accent-base` | `#6366f1` | `#6366f1` | `#8586d1` |
| `--accent-text` | `#a5b4fc` | `#a5b4fc` | `#a9abdd` |
| `--accent-strong` | `#4f46e5` | `#4f46e5` | `#4b4d8c` |
| `--accent-press` | `#5b5ee8` | `#5b5ee8` | `#5f61a8` |
| `--border` | `#2e2e42` | `#1f1f1f` | `#2a2a38` |
| `--border-strong` | `#3d3d55` | `#2b2b2b` | `#3a3a4c` |
| `--card-hi` | `rgba(255,255,255,.05)` | `rgba(255,255,255,.045)` | `rgba(255,255,255,.04)` |
| `--chrome` | `rgba(11,11,17,.94)` | `rgba(0,0,0,.94)` | `rgba(18,18,24,.94)` |
| `--scrim` | `rgba(5,5,10,.78)` | `rgba(0,0,0,.82)` | `rgba(10,10,14,.72)` |
| `--accent-soft` | `rgba(99,102,241,.15)` | `rgba(99,102,241,.22)` | `rgba(133,134,209,.16)` |
| `--accent-soft-2` | `rgba(99,102,241,.20)` | `rgba(99,102,241,.30)` | `rgba(133,134,209,.22)` |
| `--shadow-pop` | 双层黑投影 | `inset 0 1px 0 rgba(255,255,255,.07)` + 黑投影 | 更浅的双层黑投影 |
| `--toast-bg` | `rgba(0,0,0,.88)` | `rgba(20,20,20,.96)` | `rgba(22,22,30,.94)` |

### 每套的取舍理由

**amoled** 只动三件事：底/卡更黑、描边更暗、阴影换成亮边。

- 强调色**沿用 dark**，没有再提亮。纯黑上 `#6366f1` 的描边对比度 4.43:1，远高于 WCAG 1.4.11 对「UI 组件边界」要求的 3:1；再提亮会让 `.btn:active` 的白字掉到 4.5 以下 —— 为一个小观感牺牲一条硬指标不划算。
- `--accent-soft` 从 `.15` 提到 `.22`：纯黑上 15% 的 tint 几乎看不见。
- `--shadow-pop` 改成顶边一道亮线。纯黑背景下 `rgba(0,0,0,.72)` 的阴影落在 `#000` 上等于不存在，弹窗会「贴」在背景上。

**soft** 给夜间长时间看用，降对比但有底线。

- 底色从近黑抬到 `#101016`（不再是「黑洞」），文字降到 `#d4d4e0`。
- 卡片和背景的亮度差从 dark 的 **1.09:1** 收到 **1.06:1**（用户要求「卡片和背景差距更小」）。
- 强调色去饱和（`hsl(239,84%,67%)` → 约 `hsl(239,45%,67%)`）。
- 正文用 `--text` 不用 `--muted`，`--text` 在 `--bg` 上 **12.90:1**；`--muted` 也保持 **5.07:1**，都在 AA 之上。低对比不等于牺牲可读性。

### 一个诚实的边界

三套主题都只覆盖 CSS 变量。**页面上还有 81 处 JS 内联硬编码颜色**（`page-net.js` 53 处、`page-sub.js` 17 处、`page-proxy.js` 9 处，几乎全在 `style="..."` 属性里），主题变量改不动它们。

表现：状态页的图表网格线、日志面板、下载/上传配色，以及设置页「当前路由器」那一行的 accent tint，在三套主题下**是同一个颜色**。这不是主题系统的 bug，是那批硬编码本身的问题（`docs/VISUAL.md` 的「没改的」第 1 条已经记过）。要彻底解决得把那 81 处换成 `var(--xxx)`，不在本次范围内。

---

## 2. 强调色的三层结构（和原生注入的冲突）

`MainActivity.injectThemeColors()` 写的是**内联样式**：

```kotlin
document.documentElement.style.setProperty('--accent', '#xxxxxx')
```

内联样式优先级高于任何 `[data-theme]` 规则。主题如果直接覆盖 `--accent`，原生注入的颜色永远赢 —— 切主题会变成「按钮跟着变了、描边和指示条没变」的半残状态。

解法是加两层中转，**Kotlin 一行不改**：

```css
:root {
  --accent: #6366f1;                   /* 原生注入点，保持原样 */
  --accent-native: var(--accent);      /* 中转：原生日后改注入这个名字，CSS 自动接上 */
  --accent-base: var(--accent-native); /* 语义层真正引用的值，主题覆盖它 */
}
[data-theme="amoled"] { --accent-base: #6366f1; }
[data-theme="soft"]   { --accent-base: #8586d1; }
```

所有规则引用 `--accent-base`，`--accent` 本身不再被任何规则使用，所以 inline 注入只能通过中转链影响默认值，盖不掉主题。

**实测**（headless Chrome `getComputedStyle`，模拟原生注入 `--accent: #ff0000`）：

| 场景 | `--accent-base` 实际值 | 结论 |
|---|---|---|
| `data-theme="amoled"` | `#a5b4fc` 档（主题值） | 主题赢 |
| `data-theme="soft"` | `#8586d1` | 主题赢 |
| `data-theme="dark"` | `#ff0000` | 原生赢，DynamicColors 在默认主题下照常生效 |
| 无 `data-theme` 属性 | `#ff0000` | 原生赢 |
| `data-theme="bogus"` | `#ff0000` | 安全回退到原生 |
| 原生改注入 `--accent-native: #00ff00` | 主题值不变 | CSS 一行不用改 |

代价：**dark 主题下强调色仍由原生 DynamicColors 决定**，所以 dark 的设备端对比度无法在 headless 里验算（headless 没有注入）。amoled / soft 因为主题覆盖了 `--accent-base`，§4 的验算值就是设备端真实值。

---

## 3. 四套按钮风格

切换方式：`<html data-btn-style="filled|outlined|soft|ghost">`。

### 三层级

每套风格下都有三个层级，关系恒定：

| 层级 | 选择器 | 语义 |
|---|---|---|
| 主按钮 | `.btn.primary` | 最强调 |
| 默认 | `.btn` | 普通动作 |
| 次要 | `.btn.ghost` | 最弱（全项目 36 处，filled 下与加系统前**完全一致**） |

另外 `page-proxy.js` 的「全部测速」写的是 `class="btn ghost"` + `data-act="test-all"`，是**隐式主按钮**，四套风格里都跟着当前风格的主按钮走。

### 各风格的实现

| 风格 | 默认 `.btn` | 主 `.btn.primary` | 次要 `.btn.ghost` |
|---|---|---|---|
| `filled` | `--accent-strong` 底 + 白字 | 同底色，加顶边高光 + 亮边 + 投影 | `--card2` 底 + `--text` |
| `outlined` | 透明底 + `--accent-base` 1px 描边 + `--accent-text` | `--accent-soft` 底 + 描边 + 内高光 | 透明底 + `--border` 描边 + `--muted` |
| `soft` | `--accent-soft` 底 + `--accent-text-2` | `--accent-soft-2` 底 + `--accent-text` + 内圈 | 透明底 + `--text` |
| `ghost` | 透明底 + `--text` | `--accent-soft` 底 + `--accent-text` | 透明底 + `--muted` |

几个实现细节：

- **结构层不写 `border`**。描边风格要加 1px 边框，如果写进基础规则，filled 风格（当前默认）每个按钮都会矮 2px —— 等于顺手改了 dark 的观感。所以边框只在 `[data-btn-style="outlined"]` 里出现。
- **filled 风格的主按钮不能靠提亮底色**。`#6366f1` 上白字只有 4.47:1，本来就是不过 AA 才换成 `#4f46e5`（6.29:1）的。所以主按钮的区分靠「顶边高光 + 亮边 + 投影」三层叠出来。
- **hover 只包在 `@media (hover: hover)` 里**。触屏 WebView 会把 `:hover` 粘在最后一个点过的元素上（点完一直亮着），直接写 `:hover` 会让幽灵按钮点完就一直带底色。
- **禁用态不用 `opacity` 糊一层**。半透明在深色底上仍然「像能点」，而且文字对比度会跟着掉。改成中性底（`--card2`）+ 次要文字（`--muted`）+ `cursor: not-allowed` + 无投影 + `transform: none`，四件事同时说「不可用」。
- **按钮高度实测 47px**（`padding: 13px` + `font-size: 15px` × `line-height 1.5`），高于 44px 触控区下限。`docs/UI_RESEARCH.md` 说的「约 41px」不成立。设置页路由器列表里那几个 `padding:6px 10px;font-size:12px` 的内联小按钮实测 **29px**，确实偏低，但它们在 `page-settings.js` 的内联样式里、且缩小是刻意的（一行放三个），本次没动。

---

## 4. 对比度验算

脚本：`/tmp/contrast.py`（无第三方依赖，自己解析 CSS、解 `var()` 链、按 WCAG 2.1 算相对亮度；`rgba` 会先合成到下层底色再算）。

门槛：正文 **4.5:1**，UI 组件边界 **3:1**（WCAG 1.4.11）。

### dark

| 检查项 | 结果 | 门槛 |
|---|---|---|
| `--text` on `--bg` | **15.93:1** | 4.5 |
| `--text` on `--card` | **14.64:1** | 4.5 |
| `--muted` on `--card` | **5.38:1** | 4.5 |
| `--accent-text` on `--card` | **9.11:1** | 4.5 |
| `--accent-text-2` on `--card` | **12.17:1** | 4.5 |
| 实心按钮 白字 on `--accent-strong` | **6.29:1** | 4.5 |
| 实心按钮按下 白字 on `--accent-press` | **4.99:1** | 4.5 |
| 描边按钮 `--accent-text` on `--card` | **9.11:1** | 4.5 |
| 染色按钮 `--accent-text-2` on soft 底 | **10.43:1** | 4.5 |
| 染色主按钮 `--accent-text` on soft2 底 | **7.33:1** | 4.5 |
| 幽灵按钮 `--text` on `--card` | **14.64:1** | 4.5 |
| 幽灵次要 `--muted` on `--card` | **5.38:1** | 4.5 |
| `--amber` on `--card` | **10.87:1** | 4.5 |
| `--green` on `--card` | **7.97:1** | 4.5 |
| `--red` on `--card` | **4.82:1** | 4.5 |
| UI 边界 `--accent-base` on `--card` | **4.06:1** | 3.0 |

### amoled

| 检查项 | 结果 | 门槛 |
|---|---|---|
| `--text` on `--bg` | **16.94:1** | 4.5 |
| `--text` on `--card` | **15.97:1** | 4.5 |
| `--muted` on `--card` | **5.87:1** | 4.5 |
| `--accent-text` on `--card` | **9.93:1** | 4.5 |
| `--accent-text-2` on `--card` | **13.27:1** | 4.5 |
| 实心按钮 白字 on `--accent-strong` | **6.29:1** | 4.5 |
| 实心按钮按下 白字 on `--accent-press` | **4.99:1** | 4.5 |
| 描边按钮 `--accent-text` on `--card` | **9.93:1** | 4.5 |
| 染色按钮 `--accent-text-2` on soft 底 | **10.75:1** | 4.5 |
| 染色主按钮 `--accent-text` on soft2 底 | **7.20:1** | 4.5 |
| 幽灵按钮 `--text` on `--card` | **15.97:1** | 4.5 |
| 幽灵次要 `--muted` on `--card` | **5.87:1** | 4.5 |
| `--amber` on `--card` | **11.86:1** | 4.5 |
| `--green` on `--card` | **8.69:1** | 4.5 |
| `--red` on `--card` | **5.26:1** | 4.5 |
| UI 边界 `--accent-base` on `--card` | **4.43:1** | 3.0 |

### soft

| 检查项 | 结果 | 门槛 |
|---|---|---|
| `--text` on `--bg` | **12.90:1** | 4.5 |
| `--text` on `--card` | **12.14:1** | 4.5 |
| `--muted` on `--card` | **5.07:1** | 4.5 |
| `--accent-text` on `--card` | **8.11:1** | 4.5 |
| `--accent-text-2` on `--card` | **10.83:1** | 4.5 |
| 实心按钮 白字 on `--accent-strong` | **7.67:1** | 4.5 |
| 实心按钮按下 白字 on `--accent-press` | **5.58:1** | 4.5 |
| 描边按钮 `--accent-text` on `--card` | **8.11:1** | 4.5 |
| 染色按钮 `--accent-text-2` on soft 底 | **8.69:1** | 4.5 |
| 染色主按钮 `--accent-text` on soft2 底 | **5.89:1** | 4.5 |
| 幽灵按钮 `--text` on `--card` | **12.14:1** | 4.5 |
| 幽灵次要 `--muted` on `--card` | **5.07:1** | 4.5 |
| `--amber` on `--card` | **10.68:1** | 4.5 |
| `--green` on `--card` | **7.83:1** | 4.5 |
| `--red` on `--card` | **4.74:1** | 4.5 |
| UI 边界 `--accent-base` on `--card` | **5.37:1** | 3.0 |

### 为达标调整过的地方

三套主题最终**全部达标**，过程中调整了两处：

1. **`--accent-press` 是新增令牌**。原来 `.btn:active` 直接用 `--accent`（`#6366f1`），白字只有 **4.47:1**，差 0.03 不过 AA。新增 `--accent-press: #5b5ee8` 后是 **4.99:1**，同时保持了「按下时提亮一档」的原有反馈方向（`#4f46e5` → `#5b5ee8` 仍是变亮）。soft 主题下按下用 `#5f61a8`（**5.58:1**）。
2. **soft 的实心按钮底色不能用 `--accent-base`**。去饱和后的 `#8586d1` 太亮，白字只有约 3:1。所以 soft 单独给了 `--accent-strong: #4b4d8c`（白字 **7.67:1**），`--accent-base` 只承担描边和指示条。

另外 soft 的 `--muted` 从 `#8a8aa0` 调到 `#87879b`（5.38 → 5.07:1）—— 降对比是主题的目的，但停在 4.5 之上。

### 令牌完整性

- `:root` 定义 **44** 个令牌；CSS 里引用的 44 个变量**全部有定义**。
- `amoled` 覆盖 13 个、`soft` 覆盖 21 个，**没有引用 `:root` 里不存在的令牌**。
- 三套主题的色值差异见 §1 的表。

---

## 5. 首帧不闪烁

`index.html` 的 `<head>` 里，**在 `<link rel="stylesheet">` 之前**有一段同步内联脚本：

```html
<html lang="zh-CN" data-theme="dark" data-btn-style="filled">
<head>
  ...
  <script>
  (function () {
    try {
      var t = localStorage.getItem('oc_theme');
      var b = localStorage.getItem('oc_btn_style');
      document.documentElement.dataset.theme = (t === 'amoled' || t === 'soft') ? t : 'dark';
      document.documentElement.dataset.btnStyle =
        (b === 'outlined' || b === 'soft' || b === 'ghost') ? b : 'filled';
    } catch (e) { /* localStorage 不可用时保持 HTML 上的默认值 */ }
  })();
  </script>
  <link rel="stylesheet" href="style.css">
```

三个要点：

1. **为什么不能放 `app.js`**：`app.js` 在 `<body>` 末尾，那时 CSS 早已应用、首帧已经画完，在那里第一次设置就必然闪一下。
2. **`<html>` 上写死 `data-theme="dark" data-btn-style="filled"`**：内联脚本被 CSP 拦掉、或 JS 被禁用时，CSS 仍然有确定默认值，不会落到「变量全空」的状态。
3. **白名单校验**：`localStorage` 是可写的，脏值不能直接进 attribute。

**实测**（在 `<link>` 之后立刻读 attribute）：`earlyTheme=dark`、`earlyBtn=filled` —— 说明内联脚本确实在 CSS 解析前就跑完了。

另外加了 `<meta name="color-scheme" content="dark">`：三套主题都是深色系，这个值不用跟着变。它让浏览器按深色渲染表单控件和首帧画布，加载瞬间不会闪一下白，顺带把设置页那个白色 checkbox 变成了深色。

---

## 6. 设置项怎么接的

`page-settings.js` 新增一张「外观」卡片，排在「语言」之后、「帮助」之前：

```
设置
├─ 路由器
├─ 配置导入 / 导出
├─ 节点故障自愈
├─ 语言
├─ 外观            ← 新增
│   ├─ 主题        [深色] [纯黑] [柔和]
│   └─ 按钮风格    [填充] [描边] [柔和] [幽灵]
├─ 帮助
└─ 当前连接（后端类型 / 名称 / API 地址 / …）
```

用分段选择器而不是 `<select>`：三四个选项用下拉要点两次，分段选择器一次到位，而且当前项一直可见 —— 设置项和它的当前值应该待在同一屏。它故意不叫 `.btn`：按钮风格是用户可切的，选择器本身必须永远清楚。

持久化：

| 键 | 值 | 写入时机 |
|---|---|---|
| `localStorage['oc_theme']` | `dark` / `amoled` / `soft` | 点选时 |
| `localStorage['oc_btn_style']` | `filled` / `outlined` / `soft` / `ghost` | 点选时 |

`app.js` 对外接口：

```js
window.OCApp.theme()        // 当前主题（以 DOM 为准）
window.OCApp.btnStyle()     // 当前按钮风格
window.OCApp.setTheme('amoled')   // 改 attribute + 写 localStorage，返回实际生效值
window.OCApp.setBtnStyle('ghost')
```

**换主题不重绘**：颜色全是 CSS 变量，改 attribute 就够。重绘反而会清掉用户正在填的表单（和 `reload()` 的既有行为一样）。实测：在路由器表单里敲 `FORM-KEPT-123`，点「纯黑」再点「幽灵」，两次切换后输入框的值都还在。

---

## 7. 已知边界 / 没法验证的

1. **真机没验**。全部结论来自 headless Chrome（390×844，`--virtual-time-budget`）。真机的字体渲染、emoji 宽度、`backdrop-filter` 表现可能有差异。
2. **dark 主题的设备端强调色验算不了**。原生 DynamicColors 会 inline 覆盖 `--accent`，headless 里没有注入。§4 里 dark 那组数字是「无原生注入」的值。
3. **81 处 JS 内联硬编码颜色不跟主题走**，见 §1 末尾。
4. **`text-autospace: normal`** 是 Chrome 140+ 才支持的属性，当前 WebView 大概率不认，加了等于没加（安全降级，不报错）。
5. **下拉刷新指示器有一条 30px 的常驻可见条**（截图顶部那条「↓ 下拉刷新」）。这是**改动前就有的**，不是本次引入：用 HEAD 的 `style.css` 跑同一页面，截图像素与改后完全一致（sha256 相同）。原因是 `#pull-indicator` 是 `top: 30px` + `height: 40px` + `translateY(-100%)`，上移 40px 后仍占 `y = -10..30`，底部 30px 留在视口内。本次没有修（不在范围内），记录在此。
6. **切换按钮风格时 `border-width` 会跳**。`.btn` 的 transition 列表里有 `background-color` / `color` / `border-color`，没有 `border-width` —— 切到 outlined 时边框立刻出现（+2px 高），颜色则用 150ms 过渡。这是刻意的：把 `border-width` 加进 transition 会变成布局抖动，更难看。

---

## 8. 复现方法

```bash
cd /home/lsl/Projects/dsh_default_workspace/openclash-panel

# 1) 对比度验算（无第三方依赖）
python3 /tmp/contrast.py app/src/main/assets/web/style.css

# 2) mock server + 静态服务器
nohup python3 tools/mock-server.py 8895 > /tmp/mock-th.log 2>&1 &
rm -rf /tmp/th-site && cp -r app/src/main/assets/web /tmp/th-site
cd /tmp/th-site
cat > _shot.html <<'EOF'
<!DOCTYPE html><html><body><script>
var q = new URLSearchParams(location.search);
localStorage.setItem('oc_cfg_v1', JSON.stringify({
  host:'127.0.0.1', port:'8895', secret:'demo', sshUser:'root', sshPort:'22', sshPassword:''
}));
localStorage.setItem('oc_theme', q.get('t') || 'dark');
localStorage.setItem('oc_btn_style', q.get('b') || 'filled');
location.href = 'index.html?view=' + (q.get('v') || 'proxy');
</script></body></html>
EOF
nohup python3 -m http.server 8894 > /tmp/httpd-th.log 2>&1 &

# 3) 三套主题各截一张
for t in dark amoled soft; do
  google-chrome --headless=new --no-sandbox --disable-gpu --hide-scrollbars \
    --user-data-dir=/tmp/cp-th-$t --screenshot=/tmp/theme-$t.png \
    --window-size=390,844 --virtual-time-budget=9000 \
    "http://127.0.0.1:8894/_shot.html?t=$t"
done

# 4) dark 是否与改动前逐像素一致（应当 sha256 相同）
rm -rf /tmp/th-head && cp -r app/src/main/assets/web /tmp/th-head
git show HEAD:app/src/main/assets/web/style.css > /tmp/th-head/style.css
# 同样方式截 /tmp/head-baseline.png，然后：
sha256sum /tmp/theme-dark.png /tmp/head-baseline.png

# 5) 用完停掉（按 PID，不要 pkill -f）
kill <mock-server 的 PID> <http.server 的 PID>
```

**注意**：量按钮的计算样式时，如果刚点过切换按钮，`getComputedStyle` 会读到**过渡中的起始值**（`.btn` 的 `background-color` / `color` 有 150ms transition），看起来像「风格没生效」。加 `--force-prefers-reduced-motion` 可以关掉过渡再量。
