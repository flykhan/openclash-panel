# UI 库与设计系统调研

> 调研时间：2026-12-26
> 项目基线：`app/src/main/assets/web/`（纯原生 JS + CSS，无构建、无 npm），`style.css` 391 行 / 16,293 字节（`1f76da5`）
> 目标：给「用户可切换的多套风格」找技术方案，同时确定中文排版与按钮变体规范

**阅读约定**——每条结论标来源类型：

- 🟦 **官方文档** —— 上游仓库 README / release / 源码、MDN、W3C、Android 官方文档
- 🟩 **社区实践** —— 开源项目实现、issue、第三方博客
- 🟥 **我的实测** —— 本次在本机跑的测量，附方法，可复现
- 🟨 **推测** —— 未经验证，需要真机确认

**体积测量方法**（🟥）：`curl` 拉 CDN 上的 min 文件，本地 `gzip -9` 压缩后取字节数。不是 npm 上的 `unpackedSize`，也不是 CDN 的 HTTP 传输大小（后者受服务端压缩影响）。测量日期 2026-12-26。

---

## 结论先行

1. **一个完整 UI 框架都不要引**。全部候选里，唯一「体积小 + 有主题机制 + 还在维护」的是 Open Props 和 Radix Colors，而这两个本质上是**设计 token 库而不是组件库**——正好是我们需要的，也正好不跟现有 HTML 结构冲突。
2. **Pico CSS 已经停止维护**（仓库 archived，v2.1.1 是最终版本），Water.css 的 master 分支最后一次提交是 2021 年，MVP.css 和 Simple.css 的暗色模式只能跟系统走、**没有手动切换入口**。这四个作为「整套引入」都不合适。
3. **主题系统用两层 CSS 自定义属性**：primitive（色板）+ semantic（语义角色）。切换靠 `<html data-theme="...">` 一个属性，不靠改变量、不靠换样式表。
4. **实测：改 `data-theme` 和改 CSS 变量的性能没有区别**（4180 元素 DOM 上都是 6.9 ms/次量级），改 1 个变量和改 14 个变量也几乎一样（5.6 vs 7.1 ms）。成本由重算的元素规模决定，跟写法无关。
5. **落地前必须先还一笔技术债**：JS 里有约 81 处硬编码颜色写在 `style="..."` 内联属性里，内联样式优先级最高，主题变量改不动它们。不先清掉，主题系统做出来一定是半残的。

---

## 1. 候选 UI 框架对比

### 1.1 总表

| 框架 | 版本 | gzip 体积 | 需要 JS | dark mode | 定制方式 | 能否只用 token | 适用性 |
|---|---|---|---|---|---|---|---|
| **Pico CSS** | 2.1.1 | 11.6 KB | 否 | `prefers-color-scheme` + `[data-theme]` | 30+ 个 `--pico-*` 变量 | ✅ 可以 | ❌ **上游已归档停更** |
| **Water.css** | 2.1.1 | 3.6 KB | 否 | 仅 `prefers-color-scheme` | 21 个 `--*` 变量 | ✅ 可以 | ❌ 无手动切换入口，master 停更于 2021 |
| **MVP.css** | 1.18.0 | 2.5 KB | 否 | 仅 `prefers-color-scheme`，且需 `<html color-mode="user">` 才生效 | 23 个 `--color-*` 变量 | ✅ 可以 | ❌ 无法手动切换 |
| **Simple.css** | 2.3.7 | 2.9 KB | 否 | 仅 `prefers-color-scheme` | 17 个 `--*` 变量 | ✅ 可以 | ❌ 无法手动切换 |
| **Bulma** | 1.0.4 | 65.0 KB | 否 | `.theme-light` / `[data-theme]` | 1608 个 `--bulma-*` | ⚠️ 变量层 183 KB，拆不出来 | ❌ 体积超限 8 倍 |
| **Bootstrap 5** | 5.3.9 | 30.8 KB | 组件要 JS | `[data-bs-theme]` | 459 个 `--bs-*` | ✅ **token 层仅 2.3 KB** | ⚠️ 只借 token |
| **Open Props** | 1.7.23 | 7.7 KB（全量） | 否 | `[data-theme=dark]` 模块 | 模块化 CSS 变量 | ✅ 可拆到 0.3 KB | ✅ **推荐借 token** |
| **Radix Colors** | 3.0.0 | 单色明暗 0.66 KB | 否 | 独立 `*-dark.css` | 12 阶色阶 | ✅ 本身就是纯 token | ✅ **推荐借色板** |
| **Tachyons** | 4.12.0 | 13.1 KB | 否 | 无内置 | 工具类 | ❌ 是工具类不是 token | ❌ 与现有语义化 HTML 冲突 |
| **Material Web** | 2.5.0 | 包体 7.9 MB | 是（Web Components） | 是 | MD3 token | ⚠️ 需要打包器才能摇树 | ❌ 必须有构建步骤 |
| **Radix Themes** | 3.3.0 | 包体 4.9 MB | 是（React） | 是 | token + 组件 | ❌ | ❌ 需要 React + 构建 |

> 补充说明：`Material Web` / `Radix Themes` 的体积是 npm `unpackedSize`（整个包，含源码和类型声明），不是最终产物。列出来是为了说明「这两条路直接堵死」——它们的设计前提是有一个打包器帮你摇树，我们没有。

### 1.2 逐个分析

#### Pico CSS 2.1.1 —— 最像答案，但上游已经关闭

🟦 **Pico CSS 官方 README 顶部写着「Pico CSS is no longer maintained. v2.1.1 is the final release.」**，GitHub 仓库 `picocss/pico` 的 `archived` 字段为 `true`，最后一次 push 是 2026-10-04。停更理由（原文）：AI 现在能直接生成「只需要的那点 CSS」，语义化 HTML 的极简框架没那么重要了；要继续活着就得用 OKLCH、cascade layers、Popover、anchor positioning 重写一遍，那是另一个项目。仓库保持可读，npm 和 CDN 长期在线，MIT 许可可自由 fork。

优点是它确实做对了我们想要的事：classless、纯 CSS、`--pico-*` 变量齐全、`[data-theme="dark"]` 手动切换、还有一套预编译的 20 个配色主题。11.6 KB gzip 也不算大。

**但停更意味着两件事**：一是遇到 WebView 兼容问题没人修；二是它的 11.6 KB 里有一部分是 `<article>` / `<table>` / `<dialog>` 这些我们根本不用、还会跟现有样式打架的组件规则。引入一个不再维护、且一半内容用不上的文件，收益为负。

结论：**不引**。它的变量命名（`--pico-color-gray-*` → `--pico-primary`）可以当参考。

#### Water.css 2.1.1 —— 最小的那个，但缺我们要的那一半

3.6 KB gzip，21 个 CSS 变量，结构干净，注释清楚。缺点只有一个但致命：**暗色模式只挂在 `@media (prefers-color-scheme: dark)` 上，没有 `[data-theme]` 手动入口**。master 分支最后一次提交是 2021-08-23。

对「用户可切换多套风格」这个需求，Water.css 提供的恰好是缺失的那一半。

#### MVP.css 1.18.0 —— 体积冠军，但主题开关是反的

2.5 KB gzip，全场最小。23 个 `--color-*` 变量，classless，风格朴素。

暗色模式的实现很有意思也很别扭：默认**强制浅色**，只有当 `<html color-mode="user">` 时才去读系统偏好。也就是说它的设计哲学是「默认别管用户，用户明确要求才跟」——这跟我们想要的「用户自己选」正好相反，而且**没有第三个选项**（既不是系统、也不是固定深色，而是「用户选 AMOLED」）。

`color-mode="user"` 这个属性名本身也说明它只考虑了「跟不跟系统」这一种开关。不适合我们。

#### Simple.css 2.3.7 —— 和 Water.css 同一类

2.9 KB gzip，17 个变量，暗色同样是 `@media (prefers-color-scheme: dark)`，没有 `data-theme`。仓库还在维护（2026-12-25 有 push，最新 release v2.3.7），但主题机制上没有我们要的东西。

#### Bulma 1.0.4 —— 体积直接出局

65 KB gzip，是 APK 里现有全部前端资源（232 KB 未压缩）的三分之一。它 1.0 版本确实重做了变量体系：编译产物里有 1608 个 `--bulma-*` 变量，也有 `.theme-light,[data-theme=light]` 和 `.theme-dark,[data-theme=dark]` 两个主题块。

问题是**变量层和组件层是同一份 Sass 编译出来的**，拆不开：光变量声明就有 183 KB 未压缩（占全文 27%），而且命名把语义和调色板混在一起（`--bulma-black-00-invert-l` 这种）。要借它的 token，成本比直接抄 Bootstrap 的高。

#### Bootstrap 5.3.9 —— 只借它的 token 层

30.8 KB gzip 太胖，但**它的设计 token 层只有 8,114 字节未压缩、gzip 后 2,257 字节，占整个文件的 3.5%**（🟥 实测，正则提取 `:root,[data-bs-theme=light]{...}` 与 `[data-bs-theme=dark]{...}` 两个块）。

这 2.3 KB 值得看，因为它展示了一个完整的语义分层：

```
原始色板   --bs-blue, --bs-gray-100 ... --bs-gray-900
语义角色   --bs-primary, --bs-secondary, --bs-success, --bs-info, --bs-warning, --bs-danger
派生角色   --bs-primary-text-emphasis, --bs-primary-bg-subtle, --bs-primary-border-subtle
组件角色   --bs-body-bg, --bs-body-color, --bs-border-color, --bs-secondary-bg
```

`text-emphasis` / `bg-subtle` / `border-subtle` 这组三件套尤其值得抄——它解决的问题跟我们一模一样：一个强调色既当底色又当文字色时对比度不够。项目现在的 `--accent` / `--accent-text` / `--accent-strong` 其实已经在手搓同一件事了。

结论：**抄结构，不引文件**。

#### Open Props 1.7.23 —— 唯一「开箱即用且可拆」的 token 库

7.7 KB gzip 是全量包，但它**是按模块发布的**，每个模块可以单独 `<link>`：

| 模块 | gzip | 内容 |
|---|---|---|
| `palette.min.css` | 299 B | 原始色板（10 个色相 × 10 阶） |
| `colors.min.css` | 1.7 KB | 语义色（`--text-1`、`--surface-1..4`、`--link`） |
| `shadows.min.css` | 494 B | 阴影 |
| `borders.min.css` | 385 B | 边框宽度 |
| `sizes.min.css` | 454 B | 尺寸 |
| `durations.min.css` | 694 B | 时长 |
| `easings.min.css` | 1.5 KB | 缓动曲线 |
| `zindex.min.css` | 92 B | z 轴层级 |
| `theme.dark.switch.min.css` | 482 B | 暗色语义映射 |
| `theme.light.switch.min.css` | 512 B | 浅色语义映射 |

🟦 官方仓库是 `argyleink/open-props`（不是 `verlok/open-props`，那个已经 404），2026-10-11 还在 push。

它最值钱的是**语义层的命名**：`--text-1`（主文字）/ `--text-2`（次文字）/ `--surface-1..4`（四层背景）/ `--shadow-strength` / `--shadow-color`。这套「数字越小越靠前」的命名比我们现在的 `--bg` / `--card` / `--card2` 更容易扩展——加第五层背景时不用想新名字。

`theme.dark.switch.min.css` 里能看到它怎么切主题（🟦 源码）：

```css
:where([data-theme=dark], .dark, .dark-theme) {
  --text-1: var(--gray-0);
  --surface-1: var(--gray-9);
  --shadow-strength: 10%;
  --shadow-color: 220 40% 2%;
  color-scheme: dark;
}
```

注意最后那行 `color-scheme: dark`——这一行会让浏览器自动把滚动条、表单控件、`::selection` 全部切成暗色，白送的东西。

**但 Open Props 也不引**：它的色板是 HSL 格式（`--gray-9: hsl(224 7% 12%)`），跟我们现在用的 hex 混在一起会很乱；而且 7.7 KB 里 `gradients` / `masks` / `animations` / `media` 这些模块我们一个都用不上。借它的**命名和分层**就够了。

#### Radix Colors 3.0.0 —— 色板质量最高，直接抄数值

每个色相 12 阶，明暗两套，还带 P3 广色域版本。单个色相的单套文件 gzip 后约 300–360 字节：

```
indigo.css       364 B gz   （浅色 12 阶）
indigo-dark.css  361 B gz   （深色 12 阶）
gray.css         302 B gz
gray-dark.css    297 B gz
```

🟥 **gray + indigo 明暗四套加起来 1,324 字节 gzip**——比我们现在的 `:root` 块（1,214 字节）只多一点点，但换来 48 个经过对比度校准的颜色。

它的 12 阶语义（🟦 官方文档 + 源码注释）：

| 阶 | 用途 |
|---|---|
| 1–2 | 应用背景 |
| 3–4 | 组件背景（低强调） |
| 5–6 | 组件背景（高强调） |
| 7–8 | 边框 |
| 9–10 | 实心背景 |
| 11 | 低对比文字（次要文字、图标） |
| 12 | 高对比文字 |

**这套语义跟我们现在的变量几乎一一对应**：`--muted` ≈ 11 阶，`--border` ≈ 7 阶，`--accent-strong` ≈ 9 阶，`--accent-text` ≈ 11 阶。也就是说，把 Radix 的数值抄进来，我们现有的语义层不用改名字。

结论：**推荐借它的数值**，特别是灰色阶——中文界面里灰色用得最多，而灰色恰恰是最难调好的。

#### Tachyons 4.12.0 —— 思路相反

13.1 KB gzip，纯工具类（`.pa3`、`.bg-near-black`、`.white-70`）。它假设你从零写 HTML，每个元素上挂一堆原子类。我们的 HTML 是 JS 模板字符串生成的语义化结构（`.card` / `.group` / `.node`），两套体系叠在一起只会让 CSS 更难读。

而且 Tachyons 没有内置暗色模式，主题得靠覆盖工具类——等于重写一遍。

#### Material Web / Radix Themes —— 直接排除

`@material/web` 包体 7.9 MB，`@radix-ui/themes` 4.9 MB（都是 npm `unpackedSize`）。它们都是 Web Components / React 组件，**设计上就假设有一个打包器帮你摇树**。放进 `assets/web/` 直接 `<script src>` 会拖进整个包，APK 体积直接翻倍。

---

## 2. 推荐方案

### 2.1 我们不引入完整框架，只借鉴 token

**理由**：

1. **体积账算不过来**。APK 现在 7.9 MB，`assets/web/` 全部未压缩 232 KB（gzip 后约 60 KB）。引一个 11–65 KB gzip 的框架，等于把前端体积翻倍到三倍，换来的是一堆我们不用、还要跟现有 `.card` / `.btn` 抢优先级的组件规则。
2. **我们的 HTML 结构已经定了**。`.card`、`.group`、`.node`、`.btn` 是 JS 模板字符串里写死的，classless 框架（Pico / Water / MVP / Simple）依赖的是「裸标签自动变好看」，跟我们的结构不匹配——我们得先覆盖掉它们的元素级样式，再写自己的，纯属负优化。
3. **我们要的是「换皮」，不是「换组件」**。五套主题改的是颜色、阴影、圆角这些**值**，不是结构。这正是 CSS 自定义属性干的事，跟用不用框架无关。
4. **token 层可以抄，而且抄得起**。Bootstrap 的 token 层 2.3 KB gzip、Radix 单色 0.66 KB gzip、Open Props 的 `palette` 模块 299 字节——这些是我们能整个拿过来的量级。

**具体借什么**：

| 借谁的 | 借什么 | 量级 |
|---|---|---|
| Bootstrap 5 | 语义分层结构：原始色板 → 语义角色 → 派生角色（`text-emphasis` / `bg-subtle` / `border-subtle`） | 抄结构，2.3 KB gzip |
| Radix Colors | 灰色阶 + 强调色阶的具体数值（12 阶，明暗各一套） | 1.3 KB gzip（gray + indigo 四文件） |
| Open Props | 语义命名（`--surface-1..4`、`--text-1/2`）+ `color-scheme` 那行白送 | 抄命名，0 KB |
| MD3 | 按钮五变体 + 高度 token（0/1/3/6/8/12 dp） | 抄规范，0 KB |

### 2.2 主题系统的具体实现

#### 2.2.1 两层结构

不要一层。一层的话，加第五套主题时每个变量都要重想一遍名字。

```
第一层 primitive（色板，永不随主题变）
  --indigo-1 ... --indigo-12
  --gray-1 ... --gray-12
  --green-9, --red-9, --amber-9 ...

第二层 semantic（语义角色，每套主题覆盖这一层）
  --bg, --surface-1, --surface-2
  --text-1, --text-2
  --border, --border-strong
  --accent, --accent-text, --accent-strong, --accent-soft
  --ok, --warn, --err
```

关键约束：**组件 CSS 只能引用第二层**。一旦某个 `.foo { color: var(--gray-7) }` 出现，这套主题就废了。

#### 2.2.2 具体 CSS

```css
/* ── 第一层：色板（所有主题共用，只定义一次）──────────────────
   数值来自 Radix Colors 3.0.0 的 gray / indigo / green / red / amber，
   明暗两套都收进来，语义层按主题挑。 */

:root {
  /* 灰阶：深色主题用 12→1 方向，浅色主题用 1→12 方向 */
  --gray-1: #fcfcfd;  --gray-2: #f9f9fb;  --gray-3: #f0f0f3;
  --gray-4: #e8e8ec;  --gray-5: #e0e1e6;  --gray-6: #d7d7dd;
  --gray-7: #cdcdd5;  --gray-8: #b9b9c4;  --gray-9: #8f8f9d;
  --gray-10: #7a7a88; --gray-11: #5c5c6b; --gray-12: #1c1c22;

  --indigo-1: #fdfdfe; --indigo-3: #edf2fe; --indigo-5: #d2deff;
  --indigo-7: #abbdf9; --indigo-9: #3e63dd; --indigo-10: #3358d4;
  --indigo-11: #3a5bc7; --indigo-12: #1f2d5c;

  --green-9: #30a46c;  --green-11: #18794e;
  --red-9: #e5484d;    --red-11: #cd2b31;
  --amber-9: #ffc53d;  --amber-11: #ad5700;

  /* ── 间距 / 圆角 / 字号：与主题无关，留在 :root ─────────────── */
  --space-1: 4px;  --space-2: 8px;  --space-3: 12px;
  --space-4: 16px; --space-5: 20px; --space-6: 24px;
  --radius-xs: 3px; --radius-sm: 8px; --radius-md: 10px;
  --radius-lg: 14px; --radius-xl: 16px;
  --fs-xs: 11px; --fs-sm: 12px; --fs-md: 13px; --fs-base: 14px;
  --fs-lg: 15px; --fs-xl: 18px; --fs-2xl: 20px;
}

/* ── 第二层：深色（默认，等价于现在的 :root 值）──────────────── */
:root,
[data-theme="dark"] {
  color-scheme: dark;
  --bg: var(--gray-12);
  --surface-1: #15151d;
  --surface-2: #1d1d28;
  --text-1: #e6e6f0;
  --text-2: #8a8aa0;
  --border: #2e2e42;
  --border-strong: #3d3d55;
  --accent: var(--indigo-9);
  --accent-text: #a5b4fc;
  --accent-text-2: #c7d2fe;
  --accent-strong: #4f46e5;
  --accent-light: #818cf8;
  --accent-soft: rgba(99, 102, 241, .15);
  --accent-soft-2: rgba(99, 102, 241, .20);
  --ok: var(--green-9);
  --warn: var(--amber-9);
  --err: var(--red-9);
  --ok-soft: rgba(34, 197, 94, .12);
  --err-soft: rgba(239, 68, 68, .12);
  --card-hi: rgba(255, 255, 255, .05);   /* 深色靠顶边高光抬层次 */
  --chrome: rgba(11, 11, 17, .94);
  --scrim: rgba(5, 5, 10, .78);
  --shadow-card: inset 0 1px 0 var(--card-hi);
}

/* ── 浅色 ─────────────────────────────────────────────────────── */
[data-theme="light"] {
  color-scheme: light;
  --bg: var(--gray-1);
  --surface-1: #ffffff;
  --surface-2: var(--gray-3);
  --text-1: var(--gray-12);
  --text-2: var(--gray-11);
  --border: var(--gray-5);
  --border-strong: var(--gray-7);
  --accent: var(--indigo-9);
  --accent-text: var(--indigo-11);
  --accent-text-2: var(--indigo-12);
  --accent-strong: var(--indigo-10);
  --accent-light: var(--indigo-9);
  --accent-soft: rgba(62, 99, 221, .10);
  --accent-soft-2: rgba(62, 99, 221, .16);
  --ok: var(--green-11);
  --warn: var(--amber-11);
  --err: var(--red-11);
  --ok-soft: rgba(48, 164, 108, .12);
  --err-soft: rgba(229, 72, 77, .12);
  --card-hi: transparent;                 /* 浅色不要顶边高光 */
  --chrome: rgba(255, 255, 255, .92);
  --scrim: rgba(20, 20, 28, .42);
  --shadow-card: 0 1px 2px rgba(16, 16, 24, .06),
                 0 1px 3px rgba(16, 16, 24, .10);  /* 浅色靠投影 */
}

/* ── AMOLED 纯黑 ──────────────────────────────────────────────── */
[data-theme="amoled"] {
  color-scheme: dark;
  --bg: #000000;
  --surface-1: #0a0a0a;
  --surface-2: #141416;
  --text-1: #f2f2f5;
  --text-2: #9a9aa8;
  --border: #26262b;
  --border-strong: #3a3a42;
  /* 其余沿用 dark 的值，靠 CSS 级联继承 */
}

/* ── 柔和 / 低对比 ────────────────────────────────────────────── */
[data-theme="soft"] {
  color-scheme: dark;
  --bg: #16161c;
  --surface-1: #1e1e26;
  --surface-2: #26262f;
  --text-1: #d4d4de;
  --text-2: #8f8f9e;
  --border: #2e2e38;
  --border-strong: #3c3c48;
  --accent: #7c83d6;
  --accent-text: #b3b8ec;
  --accent-strong: #6a72c4;
  --accent-light: #949ad9;
}

/* ── 高对比 / 无障碍 ──────────────────────────────────────────── */
[data-theme="contrast"] {
  color-scheme: dark;
  --bg: #000000;
  --surface-1: #0d0d12;
  --surface-2: #1a1a22;
  --text-1: #ffffff;
  --text-2: #d0d0dc;      /* 从 8a8aa0 提到 d0d0dc，白底对比度 5.38:1 → 12.6:1 */
  --border: #5a5a70;      /* 从 2e2e42 提到 5a5a70，UI 边界 ≥ 3:1 */
  --border-strong: #808098;
  --accent: #8b93ff;
  --accent-text: #c3c8ff;
  --accent-strong: #6b74f0;
  --accent-light: #a5acff;
  --accent-soft: rgba(139, 147, 255, .28);
  --accent-soft-2: rgba(139, 147, 255, .38);
  --card-hi: rgba(255, 255, 255, .10);
}
```

#### 2.2.3 主题切换性能

🟥 **实测**。方法：本机 Chrome 159 headless（Linux 桌面），构造 4180 个元素的 DOM（模拟 220 张节点卡片，每张含组头、三个节点行、选中态、主按钮、输入框），用 CDP `Tracing` 抓 `UpdateLayoutTree` 事件（就是样式重算），每次切换后强制一次 `getBoundingClientRect()` + `getComputedStyle()` 结算。每种写法独立重新加载页面，重复 5 次取中位数，每次运行 60 次切换。

| 写法 | 中位数 | 最小–最大 |
|---|---|---|
| `documentElement.setAttribute('data-theme', ...)` | **6.88 ms** | 5.96 – 14.23 |
| 逐个 `style.setProperty()` × 14 个变量 | **7.06 ms** | 5.84 – 12.22 |
| 只改 1 个变量（`--bg`） | **5.60 ms** | 5.15 – 10.94 |

**结论**：

1. **改属性和改变量没有性能差别**（6.88 vs 7.06，差值在噪声内）。选 `data-theme` 的理由是可读性和可维护性，不是性能。
2. **改 1 个变量和改 14 个变量也几乎一样**（5.60 vs 7.06，只差 26%）。成本由「有多少元素需要重算样式」决定，不由「改了几个变量」决定。所以不要为了性能去合并变量——那会让代码更难读，收益接近零。
3. 6.9 ms 是**桌面 Chrome** 的数字。🟨 推测真机 Android WebView 会慢 3–10 倍，即 20–70 ms。这是一次性成本（用户点一下），不是每帧成本，可以接受；但如果将来要做「跟随系统实时切换」，就要注意别在 `onConfigurationChanged` 里高频触发。

**一个反直觉的坑**：换 `<link>` 样式表**不是**更快的方案。实测换 link 的 `UpdateLayoutTree` 只有 1.07 ms，但那是假的——新样式表是异步加载的，强制结算时新表还没到，浏览器重算时发现值没变，走了早退路径。真实代价是「网络/解析 + 一次闪白」，比改属性差得多。

#### 2.2.4 避免 FOUC

我们的资源是本地的（`WebViewAssetLoader`），CSS 解析很快，所以 FOUC 的风险不在样式表加载，而在**「主题是在 JS 里才应用的」**。

三层防护，从强到弱：

1. **默认主题直接写死在 HTML 上**：`<html lang="zh-CN" data-theme="dark">`。脚本挂了、localStorage 被清了、JS 还没跑，页面都是对的。
2. **`<head>` 里、`<link rel="stylesheet">` 之前放内联脚本**读 localStorage 覆盖：

   ```html
   <html lang="zh-CN" data-theme="dark">
   <head>
   <meta charset="utf-8">
   <script>
   try {
     var t = localStorage.getItem('oc.theme');
     if (t) document.documentElement.setAttribute('data-theme', t);
   } catch (e) {}
   </script>
   <link rel="stylesheet" href="style.css">
   </head>
   ```

   这段必须内联、必须在 CSS 之前——外链脚本会阻塞、异步脚本会太晚。

3. **原生侧不要抢跑**。项目里 `MainActivity.onCreate` 有一次 `evaluateJavascript`，注释已经记录了它经常打在 `about:blank` 上被丢弃。主题注入不要走这条路，走 `onPageFinished` 或者干脆让前端自己读。

另外：`color-scheme` 那个属性（`color-scheme: dark`）不是装饰，它会让浏览器自动把滚动条、`<input>` 的默认外观、`::selection` 切成对应模式。不写的话，浅色主题下滚动条还是黑的。

#### 2.2.5 ⚠️ 一个必须先解决的冲突

`MainActivity.injectThemeColors()`（`MainActivity.kt:150`）在 `onPageFinished` 里执行：

```kotlin
val js = "document.documentElement.style.setProperty('--accent','#" + cssHex(primary) + "');"
```

**`documentElement.style` 是内联样式，优先级高于任何 `[data-theme="..."]` 规则。** 后果：

- 用户切到浅色主题，`--accent` 还是 Material You 取来的那个色，主题的强调色不生效；
- 更麻烦的是它只覆盖了 `--accent`，而 `--accent-strong` / `--accent-text` / `--accent-soft` 仍然是主题值——四个变量来自两套体系，颜色会对不上。

**改法**（二选一）：

- **推荐**：原生改写成注入一个 primitive 层的变量，语义层去引用它：

  ```kotlin
  // 原生
  document.documentElement.style.setProperty('--accent-native', '#' + cssHex(primary))
  ```
  ```css
  :root { --accent-native: #6366f1; }
  [data-theme] { --accent: var(--accent-native); }
  ```

  这样主题负责「强调色在浅色/深色下用哪个阶」，原生负责「色相是什么」，两者正交。

- 或者：原生改成设置 `data-accent` 属性，前端用 `[data-accent="..."]` 规则覆盖。

顺便：`injectThemeColors()` 在 `onPageFinished` 才跑，意味着首屏已经用默认强调色画完了一遍，然后跳一下。如果做成上面那样，可以把注入提前到 `onPageStarted`（此时 DOM 还没建，`documentElement.style` 仍然可以设，只是要等 CSS 加载完才生效——需要验证）。

#### 2.2.6 必须先还的债：JS 里的硬编码颜色

🟥 统计（`grep -o '#[0-9a-fA-F]\{3,8\}\|rgba\?([^)]*)'`）：

| 文件 | 硬编码颜色处数 |
|---|---|
| `page-net.js` | 53 |
| `page-sub.js` | 17 |
| `page-proxy.js` | 9 |
| `page-history.js` | 1 |
| `page-settings.js` | 1 |
| **合计** | **约 81** |

它们几乎全是写在模板字符串的 `style="..."` 内联属性里（`page-net.js` 里有 76 处 `style=`）。例如：

```js
'<div style="color:#22c55e">' + fmtBytes(up) + '</div>'
'<div style="color:#60a5fa">' + fmtBytes(down) + '</div>'
'<button class="btn" style="...;background:#ef4444">断开全部</button>'
'<span style="...;background:rgba(99,102,241,.18);color:#a5b4fc">…</span>'
```

内联样式的优先级高于任何样式表规则（除非用 `!important`）。也就是说，**主题变量改不动这 81 处**——切到浅色主题后，这些地方仍然是深色调，会成为最明显的破绽。

两条路：

- **A（推荐）**：把 `style="color:#22c55e"` 换成 `style="color:var(--ok)"`。改动是机械替换，风险低，且以后主题加多少套都不用再管。
- **B**：定义一组语义工具类（`.c-ok`、`.c-err`、`.c-warn`、`.c-accent`、`.bg-err`），把内联样式换成 class。更干净，但要动 HTML 结构，且要跟现有 `.btn` 等类抢优先级。

另外 `page-net.js` 里那个 `{ key: 'error', label: '错误', color: '#ef4444' }` 是**数据里的颜色**，不是样式。这种要改成 `color: 'var(--err)'`，或者干脆存 token 名、渲染时再映射。

### 2.3 按钮风格系统

#### 2.3.1 规范对照

🟦 **Material Design 3** 定义了 5 种按钮（来源：M3 组件文档 + Android Compose 官方文档的对照表）：

| MD3 类型 | 外观 | 用途 |
|---|---|---|
| Filled | 实心底 + 对比文字 | 高强调，主操作（submit / save） |
| Filled tonal | 底色跟随 surface 的色调 | 也是主/次主操作，视觉重量略低 |
| Elevated | 带阴影的实心按钮 | 与 tonal 类似，靠高度突出 |
| Outlined | 只有边框，无填充 | 中强调，次要操作（Cancel / Back） |
| Text | 无底无框，只有文字 | 低强调，导航链接、Learn more |

🟦 MD3 的尺寸规范：默认高度 **40dp**（M2 是 36dp），**全圆角**，标签用 Label Large（14sp / Medium），水平内边距 24dp（M3 Expressive 的小按钮建议 16dp）。

🟦 MD3 高度 token（来源：Compose `ElevationTokens.kt` 源码）：

```
Level0 = 0dp   Level1 = 1dp   Level2 = 3dp
Level3 = 6dp   Level4 = 8dp   Level5 = 12dp
```

🟦 **Apple HIG** 的按钮风格是另一套命名，来自 `UIButtonConfiguration`：

| HIG | 外观 | 对应我们的 |
|---|---|---|
| `plain` | 透明底 | ghost |
| `gray` | 灰底 | soft |
| `tinted` | 强调色文字 | ghost 的强调版 |
| `filled` | 强调色填充 | filled |
| `bordered` | 边框样式 | outlined |
| `borderedTinted` | 着色 + 边框 | outlined 的强调版 |
| `borderedProminent` | 醒目的着色边框 | outlined 的强版 |

**映射关系**（🟩 我的归纳）：

```
我们要的         MD3              Apple HIG
filled       = Filled          = filled
soft         = Filled tonal    = gray / tinted
elevated     = Elevated        = filled + 阴影
outlined     = Outlined        = bordered
ghost        = Text            = plain
```

#### 2.3.2 CSS 实现思路

**核心原则：一个变体只改一组变量，不重复写结构。** 这样加第六个变体是一条规则，而不是复制粘贴 40 行。

```css
/* ── 结构层：所有按钮共用，与变体无关 ────────────────────────── */
.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);

  /* 触控区 44px 是硬要求（WCAG 2.5.5 建议 44×44），视觉高度另算 */
  min-height: 44px;
  padding: 0 var(--space-4);
  border-radius: var(--radius-md);
  border: 1px solid var(--_bd);
  font-size: var(--fs-lg);
  font-weight: 600;
  line-height: 1;
  font-family: inherit;
  color: var(--_fg);
  background: var(--_bg);
  box-shadow: var(--_shadow);

  transition: background-color .15s ease, border-color .15s ease,
              box-shadow .15s ease, transform .08s ease;

  /* 变体只覆盖这 5 个私有变量 */
  --_bg: transparent;
  --_fg: var(--accent-text);
  --_bd: transparent;
  --_shadow: none;
  --_bg-active: var(--accent-soft-2);
}

/* ── 变体层：每个变体一条规则 ────────────────────────────────── */

/* 填充 */
.btn[data-variant="filled"] {
  --_bg: var(--accent-strong);
  --_fg: #fff;
  --_bd: transparent;
  --_bg-active: var(--accent);
}

/* 柔和 / 色调填充（MD3 Filled tonal） */
.btn[data-variant="soft"] {
  --_bg: var(--accent-soft);
  --_fg: var(--accent-text);
  --_bd: transparent;
  --_bg-active: var(--accent-soft-2);
}

/* 描边 */
.btn[data-variant="outlined"] {
  --_bg: transparent;
  --_fg: var(--accent-text);
  --_bd: var(--border-strong);
  --_bg-active: var(--accent-soft);
}
/* 描边按钮在按下时要让边框也变色，否则只有底色在动，反馈很弱 */
.btn[data-variant="outlined"]:active { --_bd: var(--accent); }

/* 幽灵 */
.btn[data-variant="ghost"] {
  --_bg: transparent;
  --_fg: var(--text-2);
  --_bd: transparent;
  --_bg-active: var(--surface-2);
}

/* 提升（MD3 Elevated：Level 2 = 3dp） */
.btn[data-variant="elevated"] {
  --_bg: var(--surface-1);
  --_fg: var(--text-1);
  --_bd: transparent;
  --_bg-active: var(--surface-2);
  --_shadow: 0 1px 2px rgba(0,0,0,.30),
             0 3px 6px rgba(0,0,0,.22);
}

/* ── 状态层 ─────────────────────────────────────────────────── */
.btn:active { background: var(--_bg-active); transform: scale(.985); }
.btn:disabled { opacity: .5; }
.btn:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}
```

**几个实现细节**：

1. **用 `data-variant` 属性而不是 `.btn-filled` / `.btn-outlined` 类名**。理由：现有 JS 里已经有 `.btn.ghost[data-act="test-all"]` 这种「用属性选择器救回主按钮权重」的补丁（`style.css:149`），说明属性选择器在这套代码里已经是既定写法，保持一致比引入新命名空间好。而且 `[data-variant]` 的优先级（0,1,0 + 0,1,0）比单类名好控制。

2. **`--_` 前缀的私有变量**。双下划线前缀是个约定，表示「这个变量只在组件内部用，外面不要碰」。好处是外层主题不用管组件内部怎么实现。

3. **`min-height: 44px` 和视觉高度分开**。MD3 说 40dp，但那是视觉高度；触控区要 44px（WCAG 2.5.5 Target Size 的 AAA 是 44×44，AA 的 2.5.8 是 24×24）。做法：`min-height: 44px` 撑触控区，视觉高度靠 `padding` 或 `box-shadow` 的视觉边界控制。现在的 `.btn` 是 `padding: 13px`，`font-size: 15px`，实际高度约 41px——**低于 44px**，这是个已有的无障碍问题。

4. **阴影在浅色主题下要换色**。`elevated` 的 `rgba(0,0,0,.30)` 在浅色底上会显得脏。正确做法是把阴影也做成主题变量：

   ```css
   :root, [data-theme="dark"] { --shadow-2: 0 1px 2px rgba(0,0,0,.30), 0 3px 6px rgba(0,0,0,.22); }
   [data-theme="light"]        { --shadow-2: 0 1px 2px rgba(16,16,24,.08), 0 3px 8px rgba(16,16,24,.12); }
   ```

   这正是 Open Props 把 `--shadow-strength` 和 `--shadow-color` 单独拎出来的原因。

5. **对比度**。`filled` 的白字在 `--accent-strong: #4f46e5` 上是 6.29:1（项目注释里已经算过），过 AA。换主题时要重算——浅色主题的 `--accent-strong: var(--indigo-10) = #3358d4`，白字对比度约 6.5:1，也过。但 `--accent: var(--indigo-9) = #3e63dd` 当**文字色**用在白底上只有 4.6:1，勉强过 AA；用在 `--surface-2`（`--gray-3 = #f0f0f3`）上会掉到 4.1:1，**不过**。所以浅色主题的 `--accent-text` 必须用 11 阶（`#3a5bc7`，白底 5.9:1）而不是 9 阶。

#### 2.3.3 按钮风格怎么让用户选

两条路：

- **全局风格**：`<html data-btn="filled">`，所有主按钮统一。简单，但牺牲了局部强调能力（比如「断开全部」应该是危险色而不是主色）。
- **按角色**：每个按钮在 JS 里声明角色（`data-variant`），主题只负责「每个角色在各主题下长什么样」。更灵活，但要改 JS。

**推荐后者**，理由：项目里已经有 `.btn.ghost[data-act="test-all"]` 这种「同一个 class 在不同页面要不同强调度」的补丁，说明「全局一套」不够用。而且按钮变体跟主题正交——用户可以选「浅色 + 描边风格」，两者是独立的两个开关。

---

## 3. 中文排版规范

### 3.1 字体栈

**推荐**：

```css
html, body {
  font-family:
    system-ui,                          /* Android: Roboto(拉丁) + 厂商 CJK；iOS: SF */
    -apple-system,                      /* 老 Safari / iOS 兜底 */
    "PingFang SC",                      /* iOS / macOS 中文 */
    "Noto Sans SC",                     /* 部分 Android / Linux 中文 */
    "Source Han Sans SC",               /* 思源黑体，部分 ROM 预装 */
    "Microsoft YaHei",                  /* Windows（调试时用得上） */
    sans-serif;
}
```

**为什么 `system-ui` 放最前**：

- 🟦 在 Android 上，`system-ui` 解析为系统 UI 字体（拉丁部分是 Roboto），CJK 字形由平台字体回退机制补上。**中文字体是厂商决定的**：AOSP 是 Noto Sans CJK SC，小米/OPPO/vivo/三星各有自己的 CJK 字体。
- 现有栈把 `-apple-system` / `BlinkMacSystemFont` 放最前，在 Android 上这两个都不命中，所以**行为跟上面等价**。保留无妨，但 `system-ui` 放前面语义更清楚。
- 🟩 Flutter 的源码注释里明确警告过这件事：「Samsung 设备预装的 CJK 字体跟 AOSP 不一样，不要假设默认字体在各设备上可用且一致」。

**不要为了「中文好看」去 bundle 字体**。🟥 实测 `@fontsource/noto-sans-sc` 的简体中文子集（仅 400 字重）woff2 是 **1,142,552 字节 ≈ 1.09 MB**。APK 现在 7.9 MB，加一个字重就是 +14%，加三个字重（400/500/700）就是 +40%。而且 woff2 在 WebView 里还要解码，首屏会变慢。**这个代价换不来多少观感提升**——国产 ROM 的 CJK 字体质量已经不差了。

### 3.2 行高

🟩 中文正文的行高下限是 **1.7–1.8**，标题 **≥1.3**。原因：中文是方块字，字面几乎占满字身框，横向笔画密集；行高压到 1.4 时，上一行的横画和下一行的横画会形成密集的横线纹理，读起来发闷。西文有升部/降部，字面天然留了上下空间，1.4–1.5 就够。

对照项目现状：

| 位置 | 现值 | 建议 |
|---|---|---|
| `html, body`（全局） | `1.5` | 保持 1.5，别全局改——它会被按钮、输入框、导航继承 |
| `.hint` | `1.6` | → `1.7` |
| `.oc-body`（引导弹窗正文） | `1.7` | ✅ 已经对的 |
| `.hist-empty` | `1.7` | ✅ |
| `.oc-err-sub` | `1.7` | ✅ |
| `.node .nm`（节点名） | 继承 1.5 | 单行，保持 |
| `.group .now`（副标题） | 继承 1.5 | 单行，保持 |

**做法**：新增一个 `--leading-body: 1.7` 和 `--leading-tight: 1.4` 两个 token，正文段落用它，UI 控件用 `line-height: 1`（按钮）或 1.4（表单）。不要把全局 `line-height` 改成 1.7——`.btn` 的 `padding: 13px` 会跟着变高，`.node` 的行高也会变，一堆布局要重调。

### 3.3 中英文混排间距

这是本次调研里**唯一被两个权威来源打脸**的地方，需要说清楚。

#### 3.3.1 `text-autospace`：Chrome 支持了，但默认关闭

🟦 **MDN browser-compat-data** 记录：`text-autospace` 在 **Chrome 140** 加入，Firefox 145、Safari 18.4。

🟦 **Chromium 源码**：2025-11-18 的 commit `[text-autospace] Remove the runtime flag`，说明「The flag has been enabled since M140」——即 Chrome 140 起默认启用这个特性。

⚠️ **但初始值是 `no-autospace`，不是规范里写的 `normal`**（MDN BCD 的 notes 明确记录了这一点，指向 csswg-drafts issue #12386）。也就是说：**必须显式写 `text-autospace: normal` 才生效**，不写等于没有。

🟥 **实测**（本机 Chrome 159）：

```
CSS.supports('text-autospace', 'normal')          → true
CSS.supports('text-autospace', 'no-autospace')    → true
CSS.supports('text-autospace', 'ideograph-alpha') → false
CSS.supports('text-autospace', 'auto')            → false
CSS.supports('text-autospace', 'insert')          → false

「中A」40px 默认宽度 66.69px，加 text-autospace: normal 后 71.69px → +5px = 0.125em
「中A」80px 默认宽度 133.36px，加 text-autospace: normal 后 143.36px → +10px = 0.125em
「中1」40px 默认 62.25px，加后 67.25px → +5px = 0.125em
```

结论：**Chrome 只实现了 `normal` 和 `no-autospace` 两个值，插入间距是 0.125em，且随字号线性缩放**。`ideograph-alpha` / `ideograph-numeric` / `auto` 这些细粒度控制都没有。

⚠️ **一个数据来源冲突**：web-platform-dx 的 Web Features Explorer 页面把 `text-autospace` 标成「Chrome Not supported」，与 MDN BCD 和 Chromium 源码矛盾。我倾向于认为那个页面统计的是 `text-autospace: auto`（它列出的 bug 429178779 正是 `auto` 值的实现 issue），或者数据滞后。**以 MDN BCD + Chromium commit 为准**，但上线前建议真机 `CSS.supports` 验一次。

#### 3.3.2 兜底方案

🟩 社区实践（pangu.js 的 Chrome 扩展、中文排版工具链）用的是**在文本里插 U+2005（四分之一 em 空格）**。实测 40px 字号下 U+2005 增加 10px = 0.25em，正好是排版规范要的「中西文之间 1/4 em」。

但这跟 `text-autospace` 会叠加（`text-autospace` 加 0.125em，U+2005 加 0.25em，合起来 0.375em，太宽）。所以要二选一：

- **推荐**：只用 `text-autospace: normal`，渐进增强。不支持的浏览器（WebView < 140）就接受「没有额外间距」——中文界面里这不算缺陷，只是不够精致。
- 如果非要精确控制：不用 `text-autospace`，在生成 HTML 时插 U+2005。但我们的文本是 JS 模板字符串拼的，插字符会污染 `textContent`（复制出来带空格），且要维护一个分词规则。**不推荐**。

**不要用的做法**：全局 `letter-spacing: 0.02em`。那会把中文字距也拉开，中文排版的字距应该是 0。

#### 3.3.3 标点挤压 `text-spacing-trim`

🟦 Chrome 123 加入，Firefox / Safari 未实现。

🟥 实测 Chrome 159 支持的取值：

```
normal       → true
space-all    → true
space-first  → true
trim-start   → true
trim-both    → false      ← 不支持
trim-all     → false      ← 不支持
no-trim      → false      ← 不支持
```

实测对行内的「中（文）」宽度没有影响（160px → 160px）——符合预期，`normal` 等价于 `trim-start`，只在**行首**挤压，行中不动。

**建议**：可以写 `text-spacing-trim: normal`，但它只影响行首的全角标点，收益很小。**优先级低于 `text-autospace`**，可以先不做。

### 3.4 字体渲染：`-webkit-font-smoothing` 是白写的

🟦 **MDN 原文**：「WebKit implements a similar property, but with different values: `-webkit-font-smoothing`. **It only works on macOS.**」Firefox 的 `-moz-osx-font-smoothing` 同理，也只在 macOS 生效。

🟦 **Chromium 源码**（`content/renderer/render_widget.cc` 的注释）：「**On Android, we never have subpixel antialiasing.**」

所以在 Android WebView 里写 `-webkit-font-smoothing: antialiased` **没有任何效果**。网上大量「深色模式文字发虚，加这句解决」的文章都是 macOS 经验。别加，加了只是增加困惑。

### 3.5 其他中文相关的坑

| 坑 | 说明 |
|---|---|
| **数字不对齐** | 延迟、流量、排行这些会变动的数字必须 `font-variant-numeric: tabular-nums`，否则 `42ms → 118ms` 会把整列顶歪。项目已经在用（`style.css:239`、`:290`），保持。 |
| **`-webkit-text-size-adjust`** | 不要设成 `none`。它会禁用浏览器对文字的自动放大，破坏无障碍。项目现在的 `index.html` 有 `width=device-width` 的 viewport，字体增强已经关了，不需要再手动设。 |
| **`word-break: break-all`** | 对中文没用（中文本来就能任意断行），但会把英文单词从中间断开。要断长串用 `overflow-wrap: anywhere`，不要全局 `break-all`。 |
| **`text-transform: uppercase`** | 对中文无效但也无害，不过对中英混排的按钮标签（比如「OK」）会改变观感。项目里没用到，别引入。 |
| **行首标点** | 浏览器默认做了禁则处理（`line-break: auto`），不需要手动处理。 |
| **标点悬挂** | 浏览器不支持 hanging punctuation，别指望。 |
| **全角空格** | 用 U+3000 做缩进在等宽字体下会跳，用 `text-indent: 2em`。 |

---

## 4. 实施建议

### 第一步：清硬编码颜色（改动最小、收益最大）

**做什么**：把 `page-net.js`（53 处）、`page-sub.js`（17 处）、`page-proxy.js`（9 处）里的内联颜色换成 `var(--...)`。

**为什么排第一**：这是主题系统的**前提**，不是优化。不换掉这 81 处，后面做多少套主题都会在日志页、订阅页、代理页露出深色调的破绽，而且到时候再改要同时验证五套主题。现在改只需要验证一套。

**顺手做**：把 `style.css` 的 `:root` 拆成 primitive / semantic 两层（2.2.2 的结构），但**先只保留深色一套**，值跟现在完全一致。这一步是纯重构，视觉零变化，可以用截图对比验证。

**验收**：`grep -c '#[0-9a-f]\{6\}'` 在 JS 里应该只剩数据定义（比如日志级别的 `color` 字段），`style="` 里的颜色应该全部消失。

### 第二步：加浅色主题，验证变量覆盖是否完整

**做什么**：加 `[data-theme="light"]` 一套，加一个临时的切换入口（比如在设置页加个按钮，或者直接用 `adb shell am start ... --es js "document.documentElement.setAttribute('data-theme','light')"` ——项目已经有这个调试通道）。

**为什么排第二**：浅色主题是最好的「变量覆盖测试」。任何漏掉的硬编码颜色，在浅色底上都会变成「深色字配深色底」或者「浅色字配浅色底」，一眼就能看出来。深色主题下漏掉的颜色反而不明显。

**验收**：切到浅色后逐页看，重点看日志页、订阅页、流量历史页的图表和状态色。

### 第三步：补齐其余主题 + 持久化 + 防 FOUC

**做什么**：
1. 加 `amoled` / `soft` / `contrast` 三套（2.2.2 已给值）
2. 设置页加主题选择器
3. localStorage 持久化 + `<head>` 内联脚本（2.2.4）
4. 修 `injectThemeColors()` 的内联 `--accent` 冲突（2.2.5）

**为什么排第三**：前三套主题共用同一套语义变量，加一套就是加一个选择器块，边际成本很低。但**持久化和 FOUC 必须一起做**——只做持久化不做 FOUC，用户每次启动都会看到一次闪白，比不持久化更糟。

### 第四步：按钮变体系统（独立于主题）

**做什么**：按 2.3.2 重写 `.btn`，加 `data-variant`。

**为什么排最后**：它跟主题是正交的，可以晚做。而且现在 `.btn` 的 `padding: 13px` / `min-height` 不足 44px 的问题，改的时候要一并处理。

**注意**：`style.css:149` 那个 `.btn.ghost[data-act="test-all"]` 的补丁，在引入 `data-variant` 之后应该删掉——它存在的意义就是「没有变体系统时手工救回主按钮权重」。

### 要避开的坑

1. **`documentElement.style` 的内联样式会压过所有主题规则**。原生侧注入、JS 里的 `style.setProperty`、模板字符串里的 `style="color:#..."`，三者都是内联，都要处理。这是本次调研里最容易踩的一个。
2. **浅色主题下阴影要换色**。深色的 `rgba(0,0,0,.72)` 投影在浅色底上是脏的，浅色的「顶边高光」在深色底上是不可见的。`--card-hi` 和 `--shadow-card` 必须成对定义。
3. **`--accent` 不能既当底色又当文字色**。项目已经踩过（`style.css:11` 的注释：当文字色只有 4.06:1）。加主题时继续保持 `--accent` / `--accent-text` / `--accent-strong` 三分。
4. **浅色主题的 `--muted` 最容易不过对比度**。深色的 `#8a8aa0` 在 `#15151d` 上是 5.38:1（注释里算过），但同样的灰度关系搬到浅色，`--gray-11: #5c5c6b` 在 `#ffffff` 上是 6.0:1，OK；如果偷懒用 `--gray-9: #8f8f9d` 就只有 2.9:1，**不过 AA**。
5. **`backdrop-filter: blur(12px)` 在国产 ROM 上可能掉帧或失效**。🟨 推测，需要真机验证。它出现在 `header`、`nav`、`#pull-indicator` 三处。如果真机发现滚动掉帧，可以按主题关掉（比如 `amoled` 主题下 `backdrop-filter: none`，纯黑底本来也不需要模糊）。
6. **localStorage 会随「清除应用数据」丢失**。主题偏好丢了我认为可以接受（重新选一次就行），但如果要做「导入/导出配置」时带上主题，记得它不在 Keystore 那条链路里。
7. **别在 `onConfigurationChanged` 里高频切主题**。每次切换是 20–70 ms 的样式重算（🟨 推测真机值），旋转屏幕时如果系统深色模式也变了，可能连续触发。
8. **`color-scheme` 别忘了写**。不写的话浅色主题下滚动条还是黑的，`<input type="checkbox">` 这些原生控件也不会跟着变。

---

## 5. 引用来源

### 框架与维护状态

| 来源 | 链接 |
|---|---|
| Pico CSS 停更声明（README 顶部） | https://github.com/picocss/pico/blob/master/README.md |
| Pico CSS 仓库（`archived: true`，最后 push 2026-10-04） | https://github.com/picocss/pico |
| Water.css 仓库（master 最后提交 2021-08-23） | https://github.com/kognise/water.css |
| MVP.css 源码（`color-mode="user"` 实现） | https://github.com/andybrewer/mvp/blob/master/mvp.css |
| MVP.css FAQ（dark mode preference） | https://andybrewer.github.io/mvp/ |
| Simple.css 源码（仅 `prefers-color-scheme`） | https://github.com/kevquirk/simple.css/blob/main/simple.css |
| Bulma 编译产物（`.theme-light,[data-theme=light]`） | https://cdn.jsdelivr.net/npm/bulma@1.0.4/css/bulma.min.css |
| Bootstrap 5.3.9 变量层 | https://cdn.jsdelivr.net/npm/bootstrap@5.3.9/dist/css/bootstrap.min.css |
| Open Props 仓库 | https://github.com/argyleink/open-props |
| Open Props 模块列表 | https://unpkg.com/open-props@1.7.23/ |
| Open Props 暗色主题模块源码 | https://unpkg.com/open-props@1.7.23/theme.dark.switch.min.css |
| Radix Colors 仓库 | https://github.com/radix-ui/colors |
| Radix Colors 文档（12 阶语义） | https://radix-ui.com/colors/docs |
| Radix Colors 单色文件 | https://unpkg.com/@radix-ui/colors@3.0.0/indigo.css |
| Tachyons | https://github.com/tachyons-css/tachyons |
| Material Web（npm 包体） | https://www.npmjs.com/package/@material/web |
| Radix Themes（npm 包体） | https://www.npmjs.com/package/@radix-ui/themes |

### 设计 token 规范

| 来源 | 链接 |
|---|---|
| DTCG Design Tokens Format Module 2025.10（首个稳定版） | https://www.designtokens.org/TR/2025.10/format/ |
| DTCG 公告：规范达到首个稳定版（2025-10-28） | https://www.w3.org/community/design-tokens/category/announcements/ |
| DTCG 主页 | https://www.designtokens.org/ |

### 按钮规范

| 来源 | 链接 |
|---|---|
| Material Design 3 · Buttons | https://m3.material.io/components/buttons |
| MD3 按钮五类型对照表（Android Compose 文档转载） | https://developer.android.com/develop/ui/compose/components/button |
| MD3 Elevation tokens | https://m3.material.io/styles/elevation/tokens |
| MD3 Elevation token 数值（Compose `ElevationTokens.kt` 源码） | https://android.googlesource.com/platform/frameworks/support/+/0b9c3cf42ca0a4d453359afb557a6f5bddb43b41/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/ElevationTokens.kt |
| Apple `UIButtonConfiguration`（plain / gray / tinted / filled / bordered / borderedTinted / borderedProminent） | https://developer.apple.com/documentation/uikit/uibuttonconfiguration |

### 主题切换性能与 FOUC

| 来源 | 链接 |
|---|---|
| Next.js 官方：Preventing flash before hydration（FOUC / FOUT 的定义与内联脚本方案） | https://nextjs.org/docs/app/guides/preventing-flash-before-hydration |
| MDN：`@property` 注册自定义属性（让变量可动画） | https://developer.mozilla.org/en-US/docs/Web/API/CSS_Properties_and_Values_API/guide |
| kaeso：主题 provider 不再在挂载时整页重排（`data-theme` 已匹配就跳过） | https://github.com/logicplanes/kaeso/commit/2107b5d2b00a6929b4d5d8121bdf4e2de24f17a1 |

### 中文排版

| 来源 | 链接 |
|---|---|
| MDN：`-webkit-font-smoothing` **只在 macOS 生效** | https://developer.mozilla.org/en-US/docs/Web/CSS/font-smooth |
| Chromium 源码注释：On Android, we never have subpixel antialiasing | https://chromium.googlesource.com/chromium/src.git/+/3c07b33798715fee176f564bc53a341489b02956%5E%21/content/renderer/render_widget.cc |
| MDN BCD：`text-autospace`（Chrome 140，初始值 `no-autospace`） | https://github.com/mdn/browser-compat-data/blob/main/css/properties/text-autospace.json |
| MDN BCD：`text-spacing-trim`（Chrome 123） | https://github.com/mdn/browser-compat-data/blob/main/css/properties/text-spacing-trim.json |
| Chromium commit：`[text-autospace] Remove the runtime flag`（flag 自 M140 起启用） | https://chromium.googlesource.com/chromium/src/+/aa6993819ab78fbca27f96bd1b9554c24989dba3 |
| Chrome 官方博客：CSS 四项 i18n 特性（text-autospace / text-spacing-trim） | https://developer.chrome.com/blog/css-i18n-features |
| W3C CSS Text Module Level 4（`text-autospace` 规范） | https://drafts.csswg.org/css-text-4/#text-autospace-property |
| Unicode UTR #59（East Asian Spacing，`text-autospace` 的分类依据） | https://www.unicode.org/reports/tr59/ |
| 中文行高参数表（正文 1.7–1.8，标题 ≥1.3） | https://www.hellofont.cn/article/line-height-spacing-guide-2026 |
| pangu.js：原生 `text-autospace` 层（Chrome 140+） | https://github.com/vinta/pangu.js/pull/301 |
| Flutter 源码注释：各平台默认字体不一致，Samsung 预装 CJK 字体不同 | https://chromium.googlesource.com/external/github.com/flutter/flutter/+/5ddc00cc0307a571b806a47f2b59f2265d9faf1d/packages/flutter/lib/src/painting/text_style.dart |
| Noto Sans SC 简体中文子集体积 | https://cdn.jsdelivr.net/npm/@fontsource/noto-sans-sc@5/files/noto-sans-sc-chinese-simplified-400-normal.woff2 |
| WCAG 2.2 · 对比度（最低） | https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html |
| WCAG 2.2 · 目标尺寸（最低） | https://www.w3.org/WAI/WCAG22/Understanding/target-size-minimum.html |

### 本项目内部引用

| 位置 | 内容 |
|---|---|
| `app/src/main/java/com/flykhan/openclash/MainActivity.kt:150` | `injectThemeColors()` 用内联 `style.setProperty('--accent', ...)` 覆盖强调色 |
| `app/src/main/assets/web/style.css:1` | 现有 `:root` 变量块（1854 字节） |
| `app/src/main/assets/web/style.css:11` | `--accent` 当文字色只有 4.06:1 的注释 |
| `app/src/main/assets/web/style.css:149` | `.btn.ghost[data-act="test-all"]` 补丁 |
| `app/src/main/assets/web/page-net.js` | 53 处硬编码颜色，76 处内联 `style=` |
| `ROADMAP.md:247` | 取色只注入强调色的原因与真机验证结论 |

---

## 附：本次实测的可复现说明

**体积**：`curl -s -o f.bin -L <CDN URL> && gzip -9 -c f.bin | wc -c`。日期 2026-12-26。

**主题切换性能**：Chrome 159.0.8154.112 headless（Linux 桌面），CDP `Tracing` 抓 `UpdateLayoutTree` 事件。测试页面 4180 个元素，模拟 220 张节点卡片。每种写法独立重新加载页面，重复 5 次取中位数，每次 60 次切换，切换后强制 `getBoundingClientRect()` + `getComputedStyle()` 结算。

**CJK 属性支持**：`CSS.supports()` 探测 + 用 `getBoundingClientRect().width` 测量「中A」「中1」「中（文）」在加/不加属性时的宽度差。Chrome 159.0.8154.112。

⚠️ 这两个测量都在**桌面 Chrome** 上做的，不是 Android WebView。真机数字需要另外测（项目已有 `adb shell am start ... --es js` 调试通道，可以直接注入测量脚本）。
