# 设置页树级导航设计

基线：commit `1f76da5` + 当前工作区（`page-settings.js` 635 行、`app.js` 708 行）。
审查对象：`app/src/main/assets/web/page-settings.js`、`style.css`、`app.js`、`docs/images/settings-routers.png`。
范围：只写设计，不改代码。所有行号按当前工作区计，工作区正被并行改动推进，引用时以函数名和卡片标题为准。

**标注约定**：每条结论后面带一个来源标记，读的时候可以按需跳过。

- `[官方]` 平台规范原文（Apple HIG / AOSP / Material / W3C）
- `[社区]` 第三方研究或实现实践（NN/g、开源项目 PR、社区整理的数值表）
- `[判断]` 我自己的推断，没有规范背书，给理由不给结论

---

## 结论先行

**推荐方案 A：折叠分组树（8 张卡片 → 6 个可折叠分组）。**

理由只有一条是决定性的：**本 App 的 WebView 没有接安卓返回键**（`MainActivity.kt` 里没有 `onBackPressed` / `OnBackPressedDispatcher`，全库也没有 `history.pushState` / `popstate`），所以任何「子页面跳转」方案都会引入一个用户可感知的缺陷 —— 二级页里按返回键直接退出 App。方案 B 的技术账不止这些，见 §2.3。

三个方案的定位：

| 方案 | 一句话 | 改动量 | 风险 | 结论 |
|---|---|---|---|---|
| A 折叠分组树 | 8 卡合 6 组，组标题可点，内容原地展开 | 约 150 行 JS/CSS，1 天 | 低，纯前端，可回退 | **推荐，本次就做** |
| B 子页面跳转 | 一级 6 行列表，点进二级页填表 | 300–500 行 + 原生返回键 | 中高，要动 `MainActivity.kt` | 不推荐现在做 |
| C 混合 | A 的折叠树 + 把最重的两组升级为子页面 | A + B 的一半 | 中 | A 的自然升级路径，二期再看 |

分类结构（8 张卡片怎么归）：

```
设置
├─ 当前连接        后端类型 / 名称 / API 地址 / 端口 / Secret / 保存 / 测试连接
├─ 路由器          多台设备列表 / 切换 / 编辑 / 删除 / 添加
├─ 自动化          节点故障自愈 / 常驻通知
├─ SSH 订阅管理    用户名 / 端口 / 密码
├─ 备份与迁移      导入配置 / 导出配置
└─ App 设置        语言 / 重新查看引导 / 清除全部配置 / Secret 位置说明
```

实现成本：**约 1 天**（半天结构 + 半天无障碍与视觉收尾），不碰原生、不碰构建、不引入依赖。

三个必须知道的坑（详见 §5.4）：

1. **折叠不能用 `OCApp.reload()` 来切换状态。** 现有代码里 `ui.exportOpen` 那套是「改状态 → 整页重建 DOM」，折叠如果照搬，动画一定失效（DOM 是新的，没有过渡起点）。
2. **`creatingNew` 是 `bind()` 里的闭包变量**，任何让 `bind()` 重跑的操作都会把它重置成 `false`，「添加路由器」会静默变成「编辑当前路由器」。
3. **保存按钮读 8 个字段且不判空**（`document.querySelector('#f-host').value.trim()`），一旦把字段挪出 DOM，保存直接抛 `TypeError`。这是方案 B 的真实成本，不是理论风险。

---

## 1. 移动端设置页的三种主流模式

先给结论：**iOS 只用「子页面跳转」，Android 用「分组 + 原地折叠」，Material 3 只定义「分组列表长什么样」而不规定导航方式。** 三者不是三个并列选项，而是三个层面：分组（信息架构）、导航（怎么到达）、列表（怎么画）。本项目要抄的是 Android 的分组方式 + Material 的列表画法，导航方式则要按自己的技术约束选。

### 1.1 iOS：分组列表 + 子页面跳转（无折叠）

长什么样：`设置` 根页是一串分组，每组一个灰色小标题 + 一张圆角卡片，卡片里每行是「标题 + 右侧值 + 右箭头」，点行进入二级页。二级页再分组，再跳三级。

官方依据 `[官方]`：

- HIG 列表页原文：「**iOS Settings uses a hierarchy of lists to help people choose options**」（iOS 设置用列表的层级结构帮用户选择）—— 注意是 *hierarchy of lists*，不是折叠 `[官方]`。
- grouped 样式的定义：「the grouped style uses **headers, footers, and additional space** to separate groups of data」（用页眉、页脚和额外留白分隔数据组）`[官方]`。
- SwiftUI `insetGrouped` 的官方描述更精确：「displays a **continuous background color that extends from the section header, around both sides of list items in the section, and down to the section footer**. This visually groups the items to a greater degree than either the inset or grouped styles do.」—— 也就是现在 iOS 设置那个「标题 + 一张连续卡片包住整组行」的样子 `[官方]`。
- 下钻用的控件有明确区分：**disclosure indicator**（右箭头）用于在层级里下钻，**info button**（ⓘ）只用于「看这一行更多的说明」，两者不能互换 `[官方]`。
- 行内文案要短：「Keep item text succinct so row content is comfortable to read」；如果一行要放很多字，应该「list item titles only, letting people choose an item to reveal its content in a detail view」`[官方]`。这句话 basically 就是「字段多就拆子页面」的官方版本。

一级分类怎么分 `[官方]`：Apple 的用户指南描述设置 App 时说「「设置」App 分为若干部分，每个部分涵盖 iPhone 的不同领域」—— **按领域（对象）分，不按使用频率分，也不按功能类型分**。根页的组是「无线局域网 / 蓝牙 / 蜂窝网络 / 通知 / 声音与触感 / 专注模式 / 屏幕使用时间 / 通用 / 显示与亮度 / 墙纸 / 辅助功能 / 隐私与安全性 / 电池 / 备份 / App 列表」。

什么时候用子页面 `[官方]`：HIG 布局页给了正面依据 —— 「Use progressive disclosure to make layouts cleaner and easier to interact with... use **disclosure triangles, menus, or nested views** to reduce how much content to initially display」。注意这里 Apple 把「nested views（嵌套视图）」和折叠三角形并列，说明 Apple 自己认为下钻和展开是同一族手段，选哪个看场景。

实现复杂度：**中高**。需要导航栈 + 返回键 + 每级一个页面。在原生 iOS 上是免费午餐（`UINavigationController`），在 WebView 里不是。

### 1.2 Android：Preference 分类 + 原地折叠

长什么样：一个 `PreferenceScreen` 里放若干 `PreferenceCategory`，每个 category 一个标题，下面挂若干行。category 可以折叠：只显示前 N 行，剩下的点一下展开。

官方依据 `[官方]`：

- **AOSP 设置设计指南**（这份文档明确说适用于「任何为 Android 应用设计设置的文档」）：
  - 「**Provide a good overview**：用户应该能一眼看懂设置界面上的所有设置项及其当前值。**设置项和它们的当前值都呈现在顶层屏幕上**」—— 折叠时也要把值显示出来，这条直接否掉了「折叠后什么都不显示」的做法。
  - 「**Organize items intuitively**：把常用的设置放在屏幕顶部。限制一个屏幕上的设置数量。**显示超过 10–15 项会让人难以承受**。把一些设置移到单独的屏幕上，做出直观的菜单」—— 这就是「什么时候该拆子页面」的官方阈值。
  - 「**Make settings easy to find**：某些情况下，把同一个设置**在两个不同的屏幕上重复**是有帮助的…… 为它创建一个单独的设置屏幕，并从多个位置设置入口点」。
  - 「**Use clear titles and state**：标题要短且有意义。避免「常规设置」这类模糊标题。**在标题下方显示状态以突出设置值**。避免通用词（设置/更改/编辑/管理/使用/选择）、避免重复区域分隔符或子屏幕标题里的词、避免术语」。
  - 页面类型分四种：设置列表（最常见）、列表展示、实体屏幕、主设置。
- **AndroidX Preference 官方文档**：`PreferenceCategory`「用于对类似 Preferences 进行分组的容器，会显示类别标题，并直观划分 Preferences 的组别」；折叠能力是官方属性 `app:initialExpandedChildrenCount` ——「启用展开式 Preference 行为的整数值，表示可在 PreferenceGroup 中显示的子级的最大数量。系统会收起所有多余子级，用户可以点按展开按钮查看」，默认 `Integer.MAX_VALUE`（全部显示）；文档还警告「如果使用此属性，请确保为 PreferenceCategory 设置键，以便在配置发生变化时（例如旋转屏幕时）系统可以正确保存和恢复状态」`[官方]`。
- **设置搜索**：Android 8.0 起设置 App 有扩展搜索，做法是每个可索引的 fragment 实现 `Indexable` 接口并提供 `SEARCH_INDEX_DATA_PROVIDER` `[官方]`。

一级分类怎么分 `[官方]`：Android 设置根页是「网络 / 连接 / 设备连接 / 应用 / 通知 / 电池 / 存储 / 声音和振动 / 显示 / 壁纸和样式 / 辅助功能 / 系统 / 关于手机」，同样是**按对象领域分**，外加一条「常用在前」（AOSP 明文要求把常用设置放顶部）。

项目很多时怎么办 `[官方]`：官方给了三条，按优先级是 **① 拆到单独屏幕 → ② 分组折叠 → ③ 搜索**。注意顺序：搜索是最后手段，AOSP 把搜索定位成「帮助找到」，不是「组织」。

实现复杂度：**低**。这是 WebView 里最容易抄的模式，因为它本质上就是「一个列表 + 每个分组一个展开按钮」。

### 1.3 Material Design 3：只规定列表长什么样

长什么样：一组连续的纵向行，行高由行内最高元素决定，只有三档：**单行 56dp、双行 72dp、三行 88dp**；行内元素默认垂直居中，**当行高 ≥ 88dp 或文本 ≥ 3 行时改为顶对齐** `[官方]`。颜色走动态取色映射，M3 Expressive 把列表分成 standard 和 segmented 两种视觉样式 `[官方]`。

要点：**M3 没有「折叠列表」这个组件**，也没有规定设置页该怎么分组。它给的是行的尺寸、对齐、颜色角色。所以「怎么分组、什么时候展开」在 M3 里是产品自己的决定，不是规范问题 `[判断]`。

分组标题的数值：M3 官方没有独立的 subheader 组件；**M2 时代有**，规格是「tile 高 48dp、Roboto Medium 14sp、颜色用次级灰（54% 黑）或 App 主题色、左对齐、左侧 16dp 内边距，长列表里可以考虑给 subheader 上色」`[官方·已废弃但数值仍被广泛沿用]`。社区实现里比较一致的取值是「iOS 分组标题 = Footnote 13pt 次级色；Material 列表 subheader = 14sp medium、句子大小写」`[社区]`。

行内文字的角色 `[社区]`：headline 用 bodyLarge、supporting 用 bodyMedium、overline 和右侧文字用 labelSmall、leading 文字用 titleMedium、图标 24dp。这套对应关系来自 M3 Expressive 的实现参考，官方页面是 JS 渲染的，抓不到原文，这里标注为社区整理 `[社区]`。

### 1.4 三种模式怎么选：一张判定表

`[判断]` 下面这张表是我的推断，但每一条都能在 §1.1–1.3 里找到对应依据：

| 场景 | 用什么 | 为什么 |
|---|---|---|
| 一组 ≤ 6 个字段，且用户需要在组之间对照 | 原地展开 | NN/g：折叠「reduce visibility and increase interaction cost」，组少时展开更省事 `[社区]` |
| 一组 ≥ 8 个字段，或是封闭任务（填完就走） | 子页面 | Apple：「字段多就把行标题列出来，点进去看内容」`[官方]` |
| 是「对象 → 详情」关系（列表 → 某一台的设置） | 子页面 | 下钻是层级导航，不是展开；iOS 用 disclosure indicator 专门表示这个 `[官方]` |
| 开关 + 一句说明 | 原地展开 | 展开一次就完事，为它开一页是净增一步 |
| 一屏超过 15 项 | 拆页或折叠 | AOSP 明文阈值 `[官方]` |
| 超过 25 项 / 8 个以上分组 | 拆页 + 搜索 | AOSP 把搜索定位成「帮助找到」，项多了才需要 `[官方]` |

NN/g 关于折叠的边界条件值得单独抄一遍 `[社区]`：**避免使用折叠的五种场景** —— ① 用户需要访问大部分内容；② 页面上可见内容本来就很少；③ 内容复杂且有多层；④ 内容无法有效分块；⑤ 需要不被打断的连续阅读流。反过来，移动端用折叠的理由是「给整个页面一个概览，缓解长页面问题，让用户直达自己想看的那块」`[社区]`。

还有一句直接支持移动端用折叠的 `[社区]`：NN/g 在《Tabs, Used Right》里写「**Accordions are particularly useful on mobile devices, where they work better than tabs due to the limited screen space.**」—— 窄屏上折叠优于标签页。这是「390px 宽度下选折叠」的社区研究依据。

---

## 2. 本项目的分类方案

### 2.0 先看现状：为什么「乱七八糟」

`docs/images/settings-routers.png` 是 390×844 的真机截图，配合源码能读出四个具体问题（都不是「卡片太多」这种模糊感受）：

1. **7 张卡片视觉权重完全相同。** 都是 `.card`：`--card` 底色 + 1px `--border` 描边 + `radius-lg` + `inset` 顶高光，尺寸一致。截图里从上到下是一串一模一样的圆角块，没有哪一块比别的更重要。`[判断]`
2. **有一张卡片没有标题。** 装「后端类型 / 名称 / API 地址 / 端口 / Dashboard Secret」的那张（当前 `page-settings.js:189-205`）**没有 `font-weight:600` 的标题行**，而它上面那张是「帮助」。于是用户看到的是一块没名字的卡片夹在「帮助」和「SSH」中间。这是「乱七八糟」最直接的一处来源。`[判断]`
3. **顺序是按开发顺序排的，不是按任何用户模型排的。** 当前 DOM 顺序：路由器 → 导入导出 → 故障自愈 → 语言 → 帮助 → 连接信息 → SSH → 常驻通知。最核心的「连接信息」排第 6，而它和排第 1 的「路由器」其实是同一个对象的两面。`[判断]`
4. **保存按钮离它保存的东西有两屏远。** `data-act="save"` 在第 8 张卡片之后，它读的 8 个字段分布在第 6、7 张卡片里。390px 屏上要往下滚两屏才能点保存。`[判断]`

顺带一个实测到的 bug：两张 `<select>` 用的是 `border:1px solid var(--line)`，但 `style.css` 里**没有 `--line` 这个令牌**（只有 `--border` / `--border-strong`）。自定义属性未定义时整个 `border` 声明失效，所以「后端类型」和「语言」两个下拉框**根本没有边框** —— 它们比旁边的输入框更难看出是可操作的。改法是把 `var(--line)` 换成 `var(--border-strong)`（`VISUAL.md` 里给输入框定的那个值）。`[判断]`（这一条是读代码 + 读 CSS 令牌表核出来的，不是推测）

### 2.1 分类结构（三个方案共用）

8 张卡片 → 6 个分组。分组维度是**对象领域**（对齐 iOS / Android 的做法），组内顺序按使用频率（对齐 AOSP 的「常用在前」）：

| # | 分组 | 收纳哪些现有卡片 / 元素 | 归属理由 |
|---|---|---|---|
| 1 | **当前连接** | 「后端类型 + 名称/API/端口/Secret」卡片 + `保存` + `测试连接` | 这四项描述的是「正在连的那台路由器的 mihomo 端点」，是同一个对象。保存按钮跟着它走，解决「两屏远」 |
| 2 | **路由器** | 「路由器」卡片（列表 + 切换/编辑/删除/添加） | 多台设备的管理。和「当前连接」是两个层级：这里是「有哪些」，那里是「当前这台怎么连」 |
| 3 | **自动化** | 「节点故障自愈」+「常驻通知」 | 两个都是「App 在后台替你做事」，且代码里已经写明故障自愈依赖常驻通知服务（`failoverHint()` 的文案），放一起能省掉用户自己发现这层依赖 |
| 4 | **SSH 订阅管理** | 「SSH（订阅管理需要）」卡片 | 独立凭证，服务于「订阅」这条业务线，和 mihomo API 是两套认证 |
| 5 | **备份与迁移** | 「配置导入 / 导出」卡片 | 低频、高风险操作，和日常配置分开，避免误触 |
| 6 | **App 设置** | 「语言」+「帮助（重新查看引导）」+ `清除全部配置` + 底部 Secret 位置说明 | 都属于「App 本身的行为」，不是「路由器配置」。`清除全部配置` 放这里，配二次确认 |

`[判断]` 为什么把「语言」和「帮助」并成一组而不是各自一组：语言是 App 级偏好、帮助是 App 级入口，两者都不指向任何路由器。硬拆成两组会得到 8 个分组，其中两个只有一行内容 —— 那正是「乱七八糟」的成因。

`[判断]` 为什么「当前连接」排第一而不是「路由器」：AOSP 要求常用在前。用户进设置页的最高频目的是「改地址 / 补密钥 / 测连接」，而「路由器列表」只有在多设备时才需要看。当前截图里只有一台路由器，此时「路由器」组是纯展示。

### 2.2 方案 A：折叠分组树（手风琴）

导航方式：**原地展开/收起**，不换页。一级就是 6 个分组标题，二级是组内字段。

HTML 结构草图（可直接落地的骨架，id 沿用现有 `f-*`，保证现有 `bind()` 不用改）：

```html
<main>
  <!-- 分组 1：默认展开（host 或 secret 未配置时） -->
  <section class="group" data-group="connection">
    <h2 class="group-h">
      <button type="button" class="group-btn"
              aria-expanded="true" aria-controls="grp-connection">
        <span class="group-title">当前连接</span>
        <span class="group-sum">192.168.1.1:9090</span>
        <span class="chev" aria-hidden="true">›</span>
      </button>
    </h2>
    <div class="group-panel" id="grp-connection">
      <div class="group-body">
        <label>后端类型</label>
        <select id="f-backend">…</select>
        <label>路由器名称</label>
        <input id="f-name" …>
        <label>Mihomo API 地址</label>
        <input id="f-host" …>
        <label>端口</label>
        <input id="f-port" …>
        <label>Dashboard Secret</label>
        <input id="f-secret" …>
        <button class="btn" data-act="save">保存</button>
        <button class="btn ghost" data-act="test">测试连接</button>
      </div>
    </div>
  </section>

  <!-- 分组 2：默认折叠，摘要告诉用户当前是哪台 -->
  <section class="group" data-group="routers">
    <h2 class="group-h">
      <button type="button" class="group-btn"
              aria-expanded="false" aria-controls="grp-routers">
        <span class="group-title">路由器</span>
        <span class="group-sum">3 台 · 当前：示例路由器</span>
        <span class="chev" aria-hidden="true">›</span>
      </button>
    </h2>
    <div class="group-panel" id="grp-routers">…原有 routerList…</div>
  </section>

  <!-- 分组 3–6 同理：automation / ssh / backup / app -->
</main>
```

配套 CSS（关键就这几条）：

```css
.group { background: var(--card); border: 1px solid var(--border);
         border-radius: var(--radius-lg); box-shadow: inset 0 1px 0 var(--card-hi);
         margin-bottom: var(--space-3); }
.group-h { margin: 0; font: inherit; }              /* 抹掉 h2 默认样式 */
.group-btn { width: 100%; min-height: 48px; padding: 0 var(--space-4);
             display: flex; align-items: center; gap: var(--space-2);
             background: none; border: 0; color: var(--text);
             font-size: var(--fs-lg); font-weight: 600; text-align: left; }
.group-sum { margin-left: auto; max-width: 55%; font-size: var(--fs-sm);
             font-weight: 400; color: var(--muted);
             overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.chev { flex: 0 0 auto; color: var(--muted);
        transition: transform .25s cubic-bezier(.4,0,.2,1); }
.group-btn[aria-expanded="true"] .chev { transform: rotate(90deg); }

/* 折叠动画：grid-template-rows 0fr → 1fr，不用测高度 */
.group-panel { display: grid; grid-template-rows: 0fr;
               transition: grid-template-rows .25s cubic-bezier(.4,0,.2,1); }
.group-panel.open { grid-template-rows: 1fr; }
.group-body { overflow: hidden; padding: 0 var(--space-4); }
.group-panel.open .group-body { padding-bottom: var(--space-4); }
```

`overflow: hidden` 是这套写法能成立的关键：grid item 的 `min-height: auto` 在 `overflow` 非 `visible` 时按 0 计算，否则 0fr 轨道会被内容的最小高度撑住、折不起来 `[官方·CSS Grid 规范行为]`。

JS 只有三件事（**注意：只切 class，不要调 `reload()`**）：

```js
// 1) 默认态：按「配置是否完整」推导，不是拍脑袋
function defaultOpen(key) {
  const c = window.OCApp.cfg || {};
  if (key === 'connection') return !(c.host && c.secret);
  if (key === 'ssh')        return !c.sshPassword;
  if (key === 'routers')    return (window.OCApp.routers() || []).length > 1;
  return false;
}

// 2) 切换：只动 DOM，不重建
function toggleGroup(btn) {
  const open = btn.getAttribute('aria-expanded') === 'true';
  const panel = document.getElementById(btn.getAttribute('aria-controls'));
  btn.setAttribute('aria-expanded', String(!open));
  panel.classList.toggle('open', !open);
  panel.inert = open;                 // 折叠时内容不可聚焦、不进无障碍树
  if (open && panel.contains(document.activeElement)) btn.focus();  // 焦点别掉到 body
}

// 3) 绑定（在 bind() 里）
document.querySelectorAll('.group-btn').forEach(function (b) {
  b.addEventListener('click', function () { toggleGroup(b); });
});
```

- 优点：改动面最小；**所有字段仍在同一个 DOM 里，`bind()` 里的保存逻辑一行都不用改**；6 个分组标题一屏可见，直接对上 AOSP 的「Provide a good overview」`[官方]`；移动端长页面友好，对上 NN/g 的移动场景结论 `[社区]`；零原生改动、零构建、可整体回退。
- 缺点：内容仍在一个 DOM 里，字段多的组展开后还是要滚；折叠状态需要自己管（默认态 + 焦点 + inert 三件事）；深层说明文字（比如 Secret 位置）被折叠藏起来后更难发现。
- 实现成本：**低**。约 150 行（JS 40 + CSS 50 + 结构改写 60），1 天以内，含自测。

### 2.3 方案 B：子页面跳转（iOS Settings 式）

导航方式：一级是 6 行「标题 + 摘要 + 右箭头」的列表，点行进二级页；二级页有返回按钮，返回后回到一级。

HTML 结构草图：

```html
<!-- 一级：设置根页 -->
<main>
  <div class="row-list">
    <button class="row" data-go="connection">
      <span class="row-title">当前连接</span>
      <span class="row-sum">192.168.1.1:9090</span>
      <span class="row-chev" aria-hidden="true">›</span>
    </button>
    <button class="row" data-go="routers">…</button>
    <button class="row" data-go="automation">…</button>
    <button class="row" data-go="ssh">…</button>
    <button class="row" data-go="backup">…</button>
    <button class="row" data-go="app">…</button>
  </div>
</main>

<!-- 二级：settings/connection -->
<main>
  <button class="back-btn" data-back>‹ 设置</button>
  <h2 class="page-title">当前连接</h2>
  <div class="card">…后端类型 / 名称 / API / 端口 / Secret / 保存…</div>
</main>
```

要落地的三件事：

1. **页内导航栈**。`app.js` 现在只有一个 `view` 字符串和 `setView()`，没有历史栈。要么在 `PageSettings` 里自己维护一个 `subView` 状态（`ui.subView = 'connection' | null`），要么改 `app.js` 的 `PAGES` 注册表。
2. **返回键**。这是硬成本：`MainActivity.kt` 里没有 `onBackPressed` 覆写，`webView.canGoBack()` 也没人调。要么加 `OnBackPressedDispatcher` 回调（改原生，约 20 行），要么接受「二级页只能用自己画的返回按钮，系统返回键会退出 App」。后者在安卓上是明显的体验缺陷 `[判断]`。
3. **拆保存逻辑**。现在一个 `data-act="save"` 同时读 `#f-host/#f-port/#f-secret/#f-name/#f-backend/#f-sshuser/#f-sshport/#f-sshpass` 八个字段，且**不判空**：

   ```js
   const host = document.querySelector('#f-host').value.trim();   // 字段不在 DOM → TypeError
   ```

   拆页后「当前连接」页里没有 SSH 字段，这段代码直接崩。要么把两组字段留在同一页，要么拆成 `saveConnection()` / `saveSsh()` 两个 handler，并重新处理 `creatingNew` / `editingId` 的归属（`editingId` 是刚加的模块级变量，`creatingNew` 还是 `bind()` 里的闭包，两者现在靠「互斥」约定配合）。

- 优点：每屏只做一件事，滚动短；二级页可以有完整的页面标题和更松弛的表单布局；符合 iOS Settings 和 AOSP「超过 10–15 项就移到单独屏幕」的做法 `[官方]`；「路由器列表 → 某台路由器」天然是对象→详情，用下钻最自然。
- 缺点：要新建导航机制和返回键处理，这是本项目从没做过的事；保存语义要重写；一级页变成 6 行纯导航，信息密度反而下降（AOSP 要求「设置和当前值呈现在顶层屏幕」，纯导航行必须自己带摘要才能满足，否则退回原点）`[官方]`。
- 实现成本：**中高**。300–500 行 JS 重构 + 约 20 行原生返回键 + 保存逻辑拆分 + 全量回归，2–4 天。

### 2.4 方案 C：混合（折叠树为骨，重表单走子页面）

导航方式：一级是折叠树（和 A 一样），但只有两组提供「在页面里打开」的入口 —— 「当前连接」和「路由器」。其余四组原地展开。

```
设置（折叠树）
├─ 当前连接        [展开/收起]  ← 组内多一个「在独立页面打开 ›」
│    └─（子页面）完整连接表单
├─ 路由器          [展开/收起]  ← 同上，进入「路由器管理」子页面
├─ 自动化          [展开/收起]  原地
├─ SSH 订阅管理    [展开/收起]  原地
├─ 备份与迁移      [展开/收起]  原地
└─ App 设置        [展开/收起]  原地
```

HTML 结构草图（在方案 A 的组头右侧加一个入口，组内保留字段）：

```html
<h2 class="group-h">
  <button type="button" class="group-btn" aria-expanded="true" aria-controls="grp-connection">
    <span class="group-title">当前连接</span>
    <span class="group-sum">192.168.1.1:9090</span>
    <span class="chev" aria-hidden="true">›</span>
  </button>
  <!-- 注意：这个按钮不能塞进 .group-btn 里（button 里不能有 button），
       必须是兄弟节点，靠绝对定位贴到右侧 -->
  <button type="button" class="group-open" data-go="connection"
          aria-label="在独立页面打开当前连接设置">⋯</button>
</h2>
```

- 优点：兼顾「一眼看全 6 组」和「重表单有专注空间」；可以渐进实施 —— 先做 A 的全部，再单独把两组升级成子页面，中间态是稳定的；「对象→详情」的那组（路由器）用下钻，符合 iOS 的 disclosure indicator 语义 `[官方]`。
- 缺点：两套导航心智模型并存，用户要学「有的组能点开、有的只能展开」；组头里放两个可点区域（展开 + 打开）在 390px 宽度下容易误触；实现量是 A 和 B 的叠加。
- 实现成本：**中**（A 的 1 天 + 子页面部分 1–2 天），且必须解决返回键问题。

### 2.5 推荐：方案 A，把 C 当二期

**推荐 A。** `[判断]` 理由按权重排：

1. **B 和 C 的前置条件是返回键，而本项目没有。** `MainActivity.kt` 里没有返回键处理，这意味着子页面方案要么改原生（超出「只改 `page-settings.js`」的范围），要么交付一个「返回键会退出 App」的二级页。为了一个折叠功能去动原生导航，不划算。
2. **A 不碰保存语义。** 现有保存 handler 依赖 8 个字段同时在 DOM 里且不判空。A 只改视觉分组，字段一个不挪，`bind()` 里那 200 行逻辑零改动。这是最大的风险差异。
3. **A 满足官方对「顶层屏幕要有概览」的要求。** AOSP 明文要求「设置和它们的当前值都呈现在顶层屏幕上」`[官方]`。6 个折叠组标题 + 每组右侧摘要，正好是这个形态；而 B 的一级如果只是 6 行导航，就得靠摘要硬撑。
4. **A 的可回退性最好。** 纯 CSS + 一个模块级状态对象，出问题就删掉 `class="group"` 退回今天的平铺卡片。
5. **A 已经能解决用户抱怨的根因。** 用户说的是「乱七八糟」，根因是 §2.0 那四条（权重相同 / 有无标题卡 / 顺序无逻辑 / 保存两屏远），四条 A 全修，一条都不需要导航。

什么时候升级到 C `[判断]`：出现下面任一情况时再动 —— ① 设置项总数超过 25；② 单个分组展开后超过一屏（约 8 个字段）；③ 真的开始做「多台路由器各自一套完整配置」的管理界面。在那之前，C 的收益不足以覆盖它的返回键成本。

---

## 3. 交互细节规范

### 3.1 默认展开还是折叠

**规则：按「配置是否完整」推导，不按使用频率、不按固定清单。** `[判断]`

| 分组 | 默认展开条件 | 依据 |
|---|---|---|
| 当前连接 | `!(cfg.host && cfg.secret)` | 没配完就必须看见，否则新用户卡住 |
| SSH 订阅管理 | `!cfg.sshPassword` | 同上；且它本来就被文案标成「可以不开」 |
| 路由器 | 路由器数量 > 1 | 只有一台时这组是纯展示，折叠掉不损失信息 |
| 自动化 / 备份与迁移 / App 设置 | 一律折叠 | 低频，且折叠后仍有摘要可判断状态 |

为什么是这个规则：NN/g 指出折叠的代价是「reduce visibility」`[社区]`，所以只折叠**已经不需要动**的东西；而 AOSP 要求「常用设置放顶部、一屏别超过 10–15 项」`[官方]` —— 首屏只展开一个组，正好落在阈值内。

效果：新用户首屏 = 1 张展开的「当前连接」+ 5 个折叠组标题；老用户首屏 = 6 个折叠组标题，一屏看完。

### 3.2 折叠状态要不要持久化

**推荐：只做会话内持久化（模块级状态对象），不写 `localStorage`。** `[判断]`

理由：

- 现成的模式就在文件里：`ui` 对象挂在模块作用域，注释里已经写明「放模块作用域而不是只放 DOM：`window.OCApp.reload()` 会整页重建 `<main>`」—— 它天然能跨 `reload()` 和跨 `setView()` 存活（模块 IIFE 只加载一次）。折叠状态塞进 `ui.collapsed = {}` 就行，零额外代码。
- 跨会话持久化的收益很低（只有 6 个组，重新点开是 1 次点击），代价是「上次折叠的东西这次凭空不见了」，而用户未必记得自己折叠过。
- WCAG 2.2 SC 3.2.3「一致导航」要求重复出现的导航在相对顺序上保持一致，「除非用户发起改变」`[官方]`。用户手动折叠算「用户发起」，本身不违规；但把三个月前的折叠状态恢复出来，用户并不会认为那是自己刚刚发起的。

如果产品坚持要跨会话记住，用这个折中版本 `[判断]`：

```js
const LS_COLLAPSED = 'oc_settings_collapsed_v1';
// 只记「用户显式折叠过」的组；默认态（按配置完整度推导）永远作为兜底
function loadCollapsed() {
  try { return JSON.parse(localStorage.getItem(LS_COLLAPSED)) || {}; }
  catch (e) { return {}; }
}
function saveCollapsed(map) {
  try { localStorage.setItem(LS_COLLAPSED, JSON.stringify(map)); } catch (e) {}
}
```

并且必须同时提供一个「全部展开」入口，否则用户可能把 6 个组全折起来之后面对一屏标题不知所措。

### 3.3 动画：`grid-template-rows` 优于 `max-height`

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| `max-height: 0 → 800px` | 兼容性最好，任何 WebView 都行 | 要拍一个数字：拍小了长内容被裁，拍大了折叠动画前半段是「空转」（视觉上先等一会儿才动） | 不推荐 |
| **`grid-template-rows: 0fr → 1fr`** | 不用测高度，内容变高（hint 文字换行）自动跟随；`overflow:hidden` 天然让 0fr 折得起来 | 需要 Chrome 107+（2022-10-25）才支持插值 `[官方·web-platform-dx]`；折叠时内容仍在 DOM 里，可被 Tab 聚焦、可被屏幕阅读器读到 | **推荐** |
| `height: auto` 过渡 | 语义最正 | 需要 `interpolate-size: allow-keywords` / `calc-size()`，Chrome 129+ 才有，太新 | 不推荐 |
| JS 量 `scrollHeight` 再过渡 `height` | 兼容性好、精确 | 每次内容变化都要重量，代码量翻倍 | 不推荐 |

关于兼容性的一个关键判断 `[判断]`：即使 WebView 老到不支持 `grid-template-rows` 插值，`0fr / 1fr` 本身仍然生效（`fr` 轨道从 Chrome 60 起就支持），只是**没有过渡动画、直接跳变**。也就是说这个方案的降级是「无动画但功能正确」，而 `max-height` 拍错数字的降级是「内容被裁掉」。降级方向不同，前者可以接受。Android WebView 随系统独立更新，2022 年 10 月之后的版本都覆盖了。

**必须配 `inert`，这是最容易漏的一点** `[判断]`：`overflow: hidden` + `0fr` 只是视觉裁剪，DOM 里那些 input 仍然可以被 Tab 键聚焦、仍然会被 TalkBack 读出来。折叠时设 `panel.inert = true`（Chrome 102+）；不支持 `inert` 的 WebView 上退回 `visibility: hidden`（在过渡的 `transitionend` 里设/清，避免动画被打断）。

动画参数 `[社区]`：时长 **250–300ms**（M3 把「展开/收起」归在 medium 段 200–300ms），缓动 `cubic-bezier(.4, 0, .2, 1)`（标准缓动，进出都用它）。加一条 `@media (prefers-reduced-motion: reduce) { .group-panel { transition: none } }`。

**绝对不要用 `OCApp.reload()` 切折叠状态。** 现有代码里 `ui.exportOpen` 的做法是「改 `ui` → `redraw()` → `OCApp.reload()` → `render()` 重建整个 `<main>`」。折叠如果照搬，每次点击都会重建 DOM：没有过渡起点，动画一定失效，而且用户会看到页面「闪一下」。折叠必须是「找到按钮和面板 → 切 class 和 aria 属性」，不碰 `render()`。`[判断]`（这条是从 `page-settings.js` 里 `redraw()` 的现有实现推出来的）

### 3.4 无障碍

按 WAI-ARIA APG 的 accordion 模式 `[官方]`：

- 组标题的文字放在 `role="button"` 的元素里（用原生 `<button>` 最省事）；
- 这个 button 包在带 `aria-level` 的 heading 里（用原生 `<h2>` 就有隐式 heading 语义），**且 button 必须是 heading 里唯一的元素** —— 所以组头右侧的「摘要」和箭头要么放进 button 内部（它们不是可交互元素，可以放），要么放到 heading 外面。方案 C 里那个「⋯ 在独立页面打开」按钮**不能**放进 heading 内，必须是兄弟节点 `[官方·APG 明确要求]`。
- button 上设 `aria-expanded="true|false"` 和 `aria-controls="<面板 id>"`；
- 面板容器**可选**加 `role="region"` + `aria-labelledby` 指向按钮，但 APG 明确警告：**「当同时可展开的面板超过约 6 个时，避免使用 region 角色，否则会造成地标泛滥」** `[官方]`。本项目正好 6 个组，卡在边界上 —— 我的处理是**不加 `region`**，只保留 heading + button + `aria-controls`。地标数量对屏幕阅读器用户是真实负担，而这里加的收益接近于零 `[判断]`。
- 键盘：Enter / Space 切换（原生 button 自带）；Tab 会依次经过所有可聚焦元素，包括展开面板里的输入框 `[官方]`。
- 焦点管理：折叠一个**包含当前焦点**的面板时，焦点会掉到 `document.body`。必须在折叠后把焦点移回组标题按钮（`toggleGroup()` 里那三行）。
- 触控目标：组标题行 `min-height: 48px`（Android 无障碍的 48dp 下限；iOS 是 44pt）`[官方]`，整行可点，不是只有文字可点。
- 不能只靠颜色表达状态：箭头用 `rotate(90deg)` 表达展开（形状变化），符合 WCAG 1.4.1「不只靠颜色」`[官方]`；摘要文字用 `--muted`（项目 CSS 注释里核对过，在 `--card` 上 5.38:1，够 AA）`[官方·项目自测]`。
- 动效跟随系统偏好：`prefers-reduced-motion: reduce` 时关过渡。

---

## 4. 视觉规范

### 4.1 标题层级：三级，靠「能不能点」区分

| 层级 | 是什么 | 字号 / 字重 / 颜色 | 能否点 | 额外标记 |
|---|---|---|---|---|
| L1 **分组标题** | 树的节点 | `--fs-lg` 15px / 600 / `--text` | **能**，整行 48px 高 | 右侧摘要 `--fs-sm` 12px / 400 / `--muted`（`max-width: 55%` + 省略号）+ 箭头 `--muted` |
| L1' **组外小标题**（可选风格） | iOS inset-grouped 那种 | `--fs-xs` 11px / 500 / `--muted`，可加大写 + `letter-spacing: .05em` | 不能 | 在卡片**外面**，上方 16px、下方 6px |
| L2 **组内字段标签** | 现有 `label` | `--fs-sm` 12px / 400 / `--muted` | 不能 | 值用 `--fs-lg` 15px / `--text` |
| L2' **组内小节标题** | 比如「导出配置 / 导入配置」 | `--fs-base` 14px / 600 / `--text` | 不能 | 无 |

**分组标题 vs 卡片标题的区别**（这是本次要解决的核心视觉问题）`[判断]`：

- **区别不在颜色，在「有没有箭头 + 有没有摘要 + 能不能点」。** 深色主题下颜色是最弱的区分手段（`--text` 和 `--muted` 的差别在低亮度屏幕上会糊掉），而且 WCAG 1.4.1 明确不允许只靠颜色传达状态。
- 分组标题必须是**可点的整行**，有 48px 的命中区和右箭头；卡片标题是**静态文字**，没有箭头。
- 现有代码里 7 张卡片的标题是 `font-weight:600; margin-bottom:4~8px` 的裸 `div` —— 视觉上它们长得像标题，行为上它们什么都不是。改造后要把「静态标题」全部删掉，让组头按钮接管这个位置。
- **不要混用两种风格。** 要么「标题在卡片内 + 箭头」（Android 风，改动最小，推荐），要么「标题在卡片外 + 卡片内是纯行列表」（iOS 风，需要把现有字段行重构成行列表）。混用会得到一种谁都不像的样子。

### 4.2 间距

沿用现有令牌，不新增 `[判断]`：

| 位置 | 值 | 说明 |
|---|---|---|
| 卡片内边距 | `--space-4` 16px | 现有值 |
| 卡片之间 | `--space-3` 12px | 现有值（`VISUAL.md` 已把 10px 改成 12px，因为原来间距小于内边距，卡片糊成一片） |
| 组头行高 | `min-height: 48px` | 触控下限 |
| 组头内左右 | `--space-4` 16px | 与卡片内边距对齐，保证标题和字段左边缘在同一条线上 |
| 组头到第一个字段 | `--space-3` 12px | 展开后标题和内容要有呼吸 |
| 字段之间 | `--space-4` 16px | 现有 `label { margin: 16px 0 6px }` 已满足 |
| 摘要与标题之间 | `--space-2` 8px | 摘要靠右，用 `margin-left: auto` 推过去 |

**对齐线**：`header` 是 `padding: 12px 16px`、`main` 是 `padding: 12px 16px`（`VISUAL.md` 已修成 16px），所以组头左边缘、字段标签左边缘、卡片左边缘应当全部落在 x=16 上。加组头时不要再引入 `padding-left` 差异 `[判断]`。

### 4.3 分隔线还是间距

- **组与组之间：用间距 + 卡片边界，不用分隔线。** 现有做法（`.card` 之间 12px 间距）已经成立，`VISUAL.md` 用格式塔接近律论证过：间距小于内边距时元素会被感知成「一整块」。这条不用改 `[社区·格式塔接近律]`。
- **组内：不加：分隔线。** `[判断]` 因为组内是**表单字段**（label + input），字段之间本来就有 label 的 16px 上边距做分隔，再加线会变成表格，390px 宽度下视觉噪音明显。分隔线适合「同构行列表」—— 比如「路由器」组里的多台设备列表，那才是该画线的地方。
- **如果采用 iOS inset-grouped 风格**：组内行之间画 1px `--border`，**最后一行不画**（`:last-child { border-bottom: 0 }`），且分隔线左端**对齐文本左边缘而不是卡片左边缘** —— 这个缩进是 iOS 分组列表的标志性细节，也是「缩进表达层级」最直接的体现 `[官方·HIG 布局页：use indentation to convey hierarchy]`。

### 4.4 缩进层级怎么表达

HIG 布局页的原话：「Align elements to make them easier to scan, and **use indentation to convey hierarchy**... people perceive indented items as subordinate to the item they follow」`[官方]`。

在本项目里 `[判断]`：

- **组内字段不缩进。** 字段标签和组标题左对齐。因为字段是「组的内容」而不是「组的子节点」，缩进会浪费 390px 里宝贵的横向空间（一个 input 少 12px 宽度，`192.168.1.1:9090` 这种值就可能截断）。
- **层级靠「字号 + 字重 + 颜色 + 间距」表达，不靠缩进。** 组标题 15px/600/`--text`，字段标签 12px/400/`--muted` —— 这个落差已经足够。
- **只有「路由器」组里的多层结构才用缩进**：如果以后要做「某台路由器 → 它的收藏节点」，二级节点缩进 `--space-4` 16px，并用一条 `--border` 竖线或更浅的底色标记从属。
- **不要用左边框竖线表达层级**：在 390px 宽度下竖线要吃掉 12px 可用宽度，而 `--border` #2e2e42 在 `--card` 上只有 1.37:1，深色主题下这条竖线几乎看不见 `[官方·项目自测对比度]`。

### 4.5 顺手可修的一处视觉 bug

两张 `<select>`（`#f-backend`、`#f-lang`）的内联样式写的是 `border:1px solid var(--line)`，但 `style.css` 的令牌表里没有 `--line`（只有 `--border` / `--border-strong` / `--border-strong`）。自定义属性未定义时整个 `border` 声明失效，这两个下拉框**没有边框**。改成 `var(--border-strong)`（`VISUAL.md` 给输入框定的那个值，`#3d3d55`，在 `--card2` 上 1.59:1）`[判断]`。这条和分组改造无关，但正好在同一个文件里，可以顺手带上。

---

## 5. 实施建议

### 5.1 第一步（半天，纯 CSS + 约 40 行 JS）

1. **先修 `creatingNew` 的作用域**。把它从 `bind()` 里挪到模块级（和刚加的 `editingId` 放一起），否则后面任何导致 `bind()` 重跑的操作都会让它静默重置。这一步独立于分组改造，且是纯 bug 修复。
2. **加分组骨架**：给 8 张卡片套上 `<section class="group" data-group="…">`，把裸 `div` 标题换成 `<h2><button class="group-btn">`。**先不删任何字段**。
3. **加 `.group` / `.group-btn` / `.group-panel` 的 CSS**（§2.2 那段）。
4. **加 `defaultOpen()` 和 `toggleGroup()`**，在 `bind()` 末尾绑定。用 `classList.toggle`，不碰 `reload()`。

验收：6 个组标题一屏可见；点击能展开/收起且有动画；折叠后 Tab 键不进入面板；折叠包含焦点的面板时焦点回到标题。

### 5.2 第二步（半天）

5. **合并卡片**：把「节点故障自愈」和「常驻通知」合进「自动化」；把 `保存` / `测试连接` 移进「当前连接」组内；把 `清除全部配置` 和底部 Secret 位置说明移进「App 设置」组。
6. **加摘要行**：连接组 `host:port`、SSH 组 `root@:22` + 「密码已保存」、路由器组 `N 台 · 当前：X`、自动化组「自愈 开/关」、App 组「简体中文」。摘要复用现有数据源（`window.OCApp.cfg` / `routers()` / `currentLang()`），不新增状态。
7. **删除组内的裸标题 `div`**（现在 8 处 `font-weight:600`），让组头接管标题职责。

验收：新用户首屏只展开「当前连接」；老用户首屏 6 个折叠组；保存按钮和它保存的字段在同一张卡片里。

### 5.3 第三步（可选，1 天）

8. 加「全部展开 / 全部收起」。
9. 无障碍收尾：`inert` 兜底（`transitionend` + `visibility`）、`prefers-reduced-motion`、焦点回归测试。
10. 用 `tools/mock-server.py` 重新截图，和 `docs/images/settings-routers.png` 做前后对比。

### 5.4 注意事项（坑清单）

1. **折叠不能用 `reload()` 切状态。** 见 §3.3。现有 `ui.exportOpen` 那套「改状态 → 整页重建」的模式不能照搬到折叠上，否则动画失效 + 页面闪烁。
2. **`creatingNew` 是 `bind()` 里的闭包变量。** `add-router` 把它设成 `true`，`edit-router` 设成 `false`。任何让 `bind()` 重跑的操作（包括未来的下拉刷新兜底）都会把它重置成 `false`，「添加路由器」会静默变成「编辑当前路由器」。**建议第一步就把它提到模块级**。
3. **保存 handler 读 8 个字段且不判空。** `document.querySelector('#f-host').value.trim()` 在字段不存在时直接抛 `TypeError`。方案 A 因为不挪字段所以无感；一旦走方案 B/C 把字段拆到子页面，必须同时拆 handler 并补判空。
4. **`inert` 不是万能的。** Chrome 102+ 支持；老 WebView 上无效，折叠内容仍可被 Tab 到。要么用 `hidden` 属性 + `transitionend`，要么 `visibility: hidden`。
5. **`overflow:hidden` + `0fr` 时内容仍进无障碍树。** 必须配 `inert` 或 `aria-hidden="true"`，否则 TalkBack 会读出折叠起来的内容 `[官方·APG 对隐藏内容的要求]`。
6. **摘要会被截断。** 390px 下 `max-width: 55%` 大约放 15–20 个汉字。别把关键信息放摘要（比如别在摘要里写 Secret 的前几位），放不下就省略号。
7. **下拉刷新和折叠手势会打架。** `bindPull()` 把 `touchstart/touchmove` 绑在 `document` 上，展开的「导入 JSON」`textarea` 在滚动时可能误触发下拉刷新。这是**已存在的问题**，折叠改造不会让它变好也不会变坏，但如果「导入配置」组默认展开，值得一起看。
8. **一次别折超过 6 组。** APG 对 `region` 地标的警告是「超过约 6 个可同时展开的面板就别用地标」，而 NN/g 也提醒折叠会降低可见性 `[官方/社区]`。6 组是上限附近，再加组就该考虑拆页了。
9. **工作区正在被并行改动。** 写这份文档时 `page-settings.js` 正在被另一个改动推进（新增 `editingId`、`i18n.js`、语言卡片，行数从 555 涨到 635），`style.css` / `app.js` / `index.html` 也都有未提交改动。**动手改样式前先 `git status` 确认，别覆盖别人的工作。**
10. **改完必须真机看一次 390px。** 所有间距和字号判断都是按 390×844 推的；`docs/images/settings-routers.png` 就是这个尺寸，可以直接对比。

---

## 6. 引用

**官方规范**

- [Apple HIG · Lists and tables](https://developer.apple.com/design/human-interface-guidelines/lists-and-tables) —— 「iOS Settings uses a hierarchy of lists」、grouped 样式定义、disclosure indicator vs info button、行文案要短
- [Apple HIG · Layout](https://developer.apple.com/design/human-interface-guidelines/layout) —— 用缩进表达层级、用负空间/容器/分隔线分组、progressive disclosure（disclosure triangles / menus / nested views）
- [Apple HIG · Typography](https://developer.apple.com/design/human-interface-guidelines/typography) —— iOS 默认 17pt / 最小 11pt，Large 尺寸档的 Footnote 13pt、Subhead 15pt、Headline 17pt semibold
- [SwiftUI · insetGrouped ListStyle](https://developer.apple.com/documentation/swiftui/liststyle/insetgrouped) —— 「continuous background color that extends from the section header, around both sides of list items... down to the section footer」
- [Apple 支持 · 在 iPhone 上查找设置](https://support.apple.com/en-cn/guide/iphone/iph079e1fe9d/ios) —— 「设置」App 分为若干部分，每个部分涵盖不同领域；支持搜索
- [AOSP · Android settings design guidelines](https://source.android.com/docs/core/settings/settings-guidelines) —— overview / 常用在前 / 一屏超过 10–15 项就拆屏 / 设置与当前值呈现在顶层 / 标题要短且显示状态
- [Android 开发者 · Preference 组件和属性](https://developer.android.com/develop/ui/views/components/settings/components-and-attributes) —— `PreferenceCategory` 的作用与 `initialExpandedChildrenCount` 的折叠语义
- [AOSP · 通用搜索](https://source.android.com/docs/core/settings/universal-search) —— Android 8.0 起的设置搜索与 `Indexable` / `SEARCH_INDEX_DATA_PROVIDER`
- [Material Design 3 · Lists](https://m3.material.io/components/lists/overview) —— 行高三档 56/72/88dp、对齐规则、standard vs segmented
- [Material Design 2 · Subheaders](https://m1.material.io/components/subheaders.html) —— 48dp 高、Roboto Medium 14sp、次级灰或主题色（已废弃，数值仍被沿用）
- [W3C WAI-ARIA APG · Accordion Pattern](https://www.w3.org/WAI/ARIA/apg/patterns/accordion/) —— heading + button + `aria-expanded` + `aria-controls`；region 地标泛滥警告；键盘交互
- [MDN · grid-template-rows](https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Properties/grid-template-rows) / [web-platform-dx · Grid animation](https://web-platform-dx.github.io/web-features-explorer/features/grid-animation/) —— `fr` 轨道 Baseline 2017-10；`grid-template-rows` 插值自 Chrome 107（2022-10-25）

**社区研究**

- [NN/g · Accordions: 5 Scenarios to Avoid Them](https://www.nngroup.com/videos/avoid-accordions/) —— 五种该避免折叠的场景；折叠「diminish content visibility and increase interaction cost」；移动端折叠的价值是给整页一个概览
- [NN/g · Tabs vs. Accordions: When to Use Each](https://www.nngroup.com/videos/tabs-vs-accordions/) —— tabs 适合少数长区块，accordion 适合多个短区块；折叠「diminish content visibility and increase interaction cost」
- [NN/g · Tabs, Used Right](https://www.nngroup.com/articles/tabs-used-right/) —— 「Accordions are particularly useful on mobile devices, where they work better than tabs due to the limited screen space」
- [Userflow · Progressive Disclosure](https://www.userflow.com/blog/progressive-disclosure-ui-design) —— 折叠组件好写，难的是判断什么该留在首屏
- [ComposePreference issue #25](https://github.com/zhanghai/ComposePreference/issues/25) —— M3 与 M3 Expressive 在列表选中态配色上的差异（官方页面抓不到时的交叉验证来源）
- [pixy-mood-tracker PR #690](https://github.com/mrzmyr/pixy-mood-tracker-app/pull/690) —— 「iOS grouped-list header = Footnote 13pt secondary label；Material list subheader = 14sp medium」的社区取值
- [ExpressiveListTile 实现参考](https://pub.dev/documentation/material_expressive_ui/0.9.1/material_expressive_ui/ExpressiveListTile-class.html) —— headline/supporting/overline/trailing 的字号角色对应关系
- [M3 Motion 令牌整理](https://github.com/pushpalroy/JetLime/blob/a0c38622b66da2fe5e7d781fde8c42b27dc3ae44/.claude/skills/compose-expert/references/material3-motion.md) —— 展开/收起归在 medium 200–300ms

**项目内文档**

- `docs/VISUAL.md` —— 令牌表、对比度实测、卡片间距与对齐的既有结论（本文件的间距/对比度直接沿用它）
- `docs/DESIGN.md` —— 设置页「后端类型」下拉该不该砍的既有讨论
- `docs/images/settings-routers.png` —— 现状截图（390×844）
- `app/src/main/assets/web/page-settings.js` / `style.css` / `app.js` / `MainActivity.kt` —— 现状代码
