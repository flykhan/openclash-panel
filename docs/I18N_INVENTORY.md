# i18n 待翻译清单

生成时间：2026-12-26（扫描快照 12:00）  
扫描文件：7 个前端 JS（`app/src/main/assets/web/`）  
扫描方法：自写 JS 词法扫描器（区分字符串 / 模板字面量 / 注释 / 日志调用），
HTML 模板再按标签切成 text node 与属性值，插值 `${...}` 单独标记。

> 与 `grep -oP` 的差异：`grep` 只能给出「整条字符串字面量」，会把 HTML 模板里的
> 多个文案算成 1 条、也会漏掉跨字符串拼接的片段。本清单以 text node / 属性值
> 为最小单位，因此条数比 `grep` 多。同一快照下 `grep -oP` 计数：540 处（含注释）。

> ⚠️ 工作区有并发编辑：本清单的行号以扫描快照为准。若其他 agent 改动了这些文件，
> 行号会漂，但「原文 → key」的映射仍然有效，按原文重新定位即可。

**总计：450 处（去重后 387 条）**  
其中要翻译 **381 条**，明确不翻译 6 条，
另有 483 行中文注释（不翻译，不计入清单）。

## 统计

| 文件 | 出现次数 | 去重后 | 其中要翻译 | 优先级分布（按表格行） |
|---|---|---|---|---|
| `page-proxy.js` | 27 | 27 | 27 | P0:16 / P1:5 / P2:6 |
| `page-net.js` | 106 | 83 | 83 | P0:55 / P1:20 / P2:10 |
| `page-sub.js` | 117 | 110 | 110 | P0:63 / P1:32 / P2:17 |
| `page-settings.js` | 115 | 112 | 110 | P0:58 / P1:43 / P2:10 |
| `page-history.js` | 35 | 33 | 33 | P0:22 / P1:6 / P2:5 |
| `onboarding.js` | 38 | 36 | 34 | P0:26 / P1:3 / P2:5 |
| `app.js` | 12 | 11 | 9 | P2:9 |
| **合计（按文件相加）** | **450** | **412** | **406** | P0:240 / P1:109 / P2:62 |

> 「去重后」按文件内去重，所以合计行是各文件相加（412）。
> **跨文件去重后实际是 387 条，其中要翻译 381 条** ——
> 差的 25 条是不同页面用了同一句（如 `刷新`、`加载中…`），
> 合并到同一个 key，详见「重复出现的字符串」。
> 跨文件去重后的优先级分布：P0:218 / P1:108 / P2:55。
> 各文件表格行数合计 417 行，比「去重后」多 5 行 —— 有 5 条文案在不同行归属不同 key（`已用` / `：` / `共` / `条` / `柔和`），已按 (文案, key) 拆行，实现时按行取 key。

### 已有 28 个 key 的覆盖情况

| 已有 key | 中文 | 清单里命中次数 | 出现位置 |
|---|---|---|---|
| `nav.proxy` | <code>代理</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `nav.net` | <code>状态</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `nav.history` | <code>历史</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `nav.sub` | <code>订阅</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `nav.settings` | <code>设置</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `app.title` | <code>OC 面板</code> | 1 | `onboarding.js` L156 |
| `app.pageNotLoaded` | <code>页面模块未加载</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `app.renderFailed` | <code>渲染失败: {0}</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `app.bindFailed` | <code>绑定失败: {0}</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `common.refresh` | <code>刷新</code> | 4 | `page-proxy.js` L406, `page-net.js` L188, `page-sub.js` L932, `page-history.js` L490 |
| `common.save` | <code>保存</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `common.cancel` | <code>取消</code> | 3 | `page-sub.js` L958, L1005, L1018 |
| `common.confirm` | <code>确定</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `common.delete` | <code>删除</code> | 2 | `page-sub.js` L1047, `page-settings.js` L110 |
| `common.edit` | <code>编辑</code> | 2 | `page-sub.js` L1043, `page-settings.js` L109 |
| `common.loading` | <code>加载中…</code> | 8 | `page-proxy.js` L384, `page-net.js` L201, L331, L395, L403, L404, `page-sub.js` L915, `page-history.js` L525 |
| `common.retry` | <code>重试</code> | 4 | `page-proxy.js` L398, `page-net.js` L306, L361, `onboarding.js` L198 |
| `common.empty` | <code>暂无数据</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `common.test` | <code>测试</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `common.timeoutOrFailed` | <code>超时或请求失败</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `status.connected` | <code>已连接</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `status.disconnected` | <code>未连接</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `status.notConfigured` | <code>未配置</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `pull.idle` | <code>下拉刷新</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `pull.release` | <code>松手刷新</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `pull.refreshing` | <code>刷新中…</code> | 2 | `page-net.js` L282, `page-sub.js` L932 |
| `pull.done` | <code>✓ 已刷新</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |
| `settings.language` | <code>语言</code> | 0 | 页面里已无中文残留（已走 i18n 或无此文案） |

**结论：28 个已有 key 里只有 8 个能直接复用，覆盖 26 处 / 8 条去重文案；其余 20 个 key 对应的文案页面里已经没有中文了。**
所以要新增约 **373 条** key。

## `page-proxy.js`

共 27 处 / 去重 27 条 / 下表 27 行（同一文案在不同行归属不同 key 时拆成多行）。

### P0 — 用户必见（按钮 / 标签 / 状态 / 标题）

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>取消收藏</code> | L113 | <code>el.title = on ? '取消收藏' : '收藏';</code> | `proxy.unfavorite` | Remove from favorites |
| 2 | <code>收藏</code> | L113 | <code>el.title = on ? '取消收藏' : '收藏';</code> | `proxy.favorite` | Add to favorites |
| 3 | <code>超时</code> | L181 | <code>if (d.fail \|\| typeof d.ms !== 'number') return { text: '超时', color: '#6b7280' };</code> | `proxy.timeout` | Timeout |
| 4 | <code>测速中 ···</code> | L218 | <code>btn.textContent = testingAll ? '测速中 ···' : '全部测速';</code> | `proxy.testingAll` | Testing… |
| 5 | <code>全部测速</code> | L218 | <code>btn.textContent = testingAll ? '测速中 ···' : '全部测速';</code> | `proxy.testAll` | Test all |
| 6 | <code>切换中…</code> | L250 | <code>sw.appendChild(document.createTextNode('切换中…'));</code> | `common.switching` | Switching… |
| 7 | <code>已生效 ✓</code> | L362 | <code>paintSwitch(group, node, 'switched', '已生效 ✓');</code> | `proxy.switched` | Applied ✓ |
| 8 | <code>失败 ✗</code> | L367 | <code>paintSwitch(group, node, 'failed', '失败 ✗');</code> | `proxy.switchFailedBadge` | Failed ✗ |
| 9 | <code>加载中…</code> | L384 | <code>if (loading) return '&lt;div class="spinner"&gt;加载中…&lt;/div&gt;';</code> | `common.loading`（已存在） | Loading… |
| 10 | <code>还没配置路由器</code> | L388 | <code>&lt;div&gt; 还没配置路由器&lt;br&gt;&lt;br&gt;</code> | `common.noRouter` | No router configured yet |
| 11 | <code>去设置</code> | L389 | <code>&lt;button class="btn" data-act="go-settings"&gt;去设置&lt;/button&gt;</code> | `proxy.goSettings` | Go to Settings |
| 12 | <code>没有拿到策略组</code> | L396 | <code>&lt;div&gt; 没有拿到策略组&lt;br&gt;</code> | `proxy.noGroups` | No proxy groups returned |
| 13 | <code>重试</code> | L398 | <code>&lt;button class="btn" data-act="retry"&gt;重试&lt;/button&gt;</code> | `common.retry`（已存在） | Retry |
| 14 | <code>刷新</code> | L406 | <code>&lt;button class="btn ghost" data-act="refresh" style="margin:0;flex:1"&gt;刷新&lt;/button&gt;</code> | `common.refresh`（已存在） | Refresh |
| 15 | <code>个节点</code> | L418 | <code>&lt;div class="now"&gt;${window.OCApp.esc(g.now)} · ${g.all.length} 个节点&lt;/div&gt;</code> | `proxy.nodeCount`<br>↳ 含插值 | {0} nodes |
| 16 | <code>测全组延迟</code> | L420 | <code>[attr title] &lt;span class="group-test" data-group-test="${window.OCApp.esc(g.name)}" title="测全组延迟" style="flex-shrink:0;marg</code> | `proxy.testGroup` | Test group latency |

### P1 — 提示 / toast / 帮助文案

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>请先在设置里添加路由器</code> | L95 | <code>if (!r) { window.OCApp.toast('请先在设置里添加路由器'); return; }</code> | `proxy.needRouter` | Add a router in Settings first |
| 2 | <code>已收藏</code> | L100 | <code>window.OCApp.toast(isFav(name) ? '已收藏' : '已取消收藏');</code> | `proxy.favorited` | Added to favorites |
| 3 | <code>已取消收藏</code> | L100 | <code>window.OCApp.toast(isFav(name) ? '已收藏' : '已取消收藏');</code> | `proxy.unfavorited` | Removed from favorites |
| 4 | <code>已切换到</code> | L363 | <code>window.OCApp.toast('已切换到 ' + node);</code> | `proxy.switchedTo` | Switched to {0} |
| 5 | <code>检查地址、密钥、是否在局域网</code> | L397 | <code>&lt;span style="font-size:12px"&gt;检查地址、密钥、是否在局域网&lt;/span&gt;&lt;br&gt;&lt;br&gt;</code> | `proxy.noGroupsHint` | Check the address, secret, and that you are on the same LAN |

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>请求超时</code> | L60 | <code>reject(new Error('请求超时'));</code> | `proxy.errTimeout` | Request timed out |
| 2 | <code>无延迟数据</code> | L80 | <code>return { fail: true, msg: (data &amp;&amp; data.message) \|\| '无延迟数据' };</code> | `proxy.errNoDelay` | No delay data |
| 3 | <code>收藏失败:</code> | L102 | <code>window.OCApp.toast('收藏失败: ' + e.message);</code> | `proxy.favFailed` | Failed to favorite: {0} |
| 4 | <code>请求失败</code> | L126 | <code>res = { fail: true, msg: (e &amp;&amp; e.message) \|\| '请求失败' };</code> | `proxy.errRequestFailed` | Request failed |
| 5 | <code>加载失败:</code> | L343 | <code>window.OCApp.toast('加载失败: ' + e.message, 3000);</code> | `common.loadFailedWith` | Failed to load: {0} |
| 6 | <code>切换失败:</code> | L368 | <code>window.OCApp.toast('切换失败: ' + e.message, 3000);</code> | `common.switchFailed` | Switch failed: {0} |

## `page-net.js`

共 106 处 / 去重 83 条 / 下表 85 行（同一文案在不同行归属不同 key 时拆成多行）。

### P0 — 用户必见（按钮 / 标签 / 状态 / 标题）

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>信息</code> | L32, L475 | <code>{ key: 'info', label: '信息', color: '#6366f1' },</code> | `net.levelInfo` | Info |
| 2 | <code>警告</code> | L33 | <code>{ key: 'warning', label: '警告', color: '#f59e0b' },</code> | `net.levelWarn` | Warning |
| 3 | <code>错误</code> | L34 | <code>{ key: 'error', label: '错误', color: '#ef4444' },</code> | `net.levelError` | Error |
| 4 | <code>调试</code> | L35 | <code>{ key: 'debug', label: '调试', color: '#8a8aa0' },</code> | `net.levelDebug` | Debug |
| 5 | <code>端口</code> | L136 | <code>return m.destinationPort ? '端口 ' + m.destinationPort : '未知目标';</code> | `common.port` | Port |
| 6 | <code>未知目标</code> | L136 | <code>return m.destinationPort ? '端口 ' + m.destinationPort : '未知目标';</code> | `net.unknownDest` | Unknown target |
| 7 | <code>断开</code> | L160, L270 | <code>&lt;button&gt; style="width:auto;margin:0;padding:6px 12px;font-size:12px;border-radius:8px;flex-shrink:0"&gt;断开&lt;/button&gt;</code> | `net.disconnect` | Close |
| 8 | <code>规则</code> | L163, L945 | <code>&lt;div style="min-width:0"&gt;&lt;div style="color:var(--muted)"&gt;规则&lt;/div&gt;</code> | `net.rules` | Rules |
| 9 | <code>链路</code> | L165 | <code>&lt;div style="min-width:0"&gt;&lt;div style="color:var(--muted)"&gt;链路&lt;/div&gt;</code> | `net.chain` | Chain |
| 10 | <code>上传</code> | L167 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;上传&lt;/div&gt;&lt;div style="color:#22c55e"&gt;${fmtBytes(up)}&lt;/div&gt;&lt;/div&gt;</code> | `net.upload` | Upload |
| 11 | <code>下载</code> | L168 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;下载&lt;/div&gt;&lt;div style="color:#60a5fa"&gt;${fmtBytes(down)}&lt;/div&gt;&lt;/div&gt;</code> | `net.download` | Download |
| 12 | <code>总流量</code> | L169 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;总流量&lt;/div&gt;&lt;div&gt;${fmtBytes(total)}&lt;/div&gt;&lt;/div&gt;</code> | `net.totalTraffic` | Total traffic |
| 13 | <code>耗时</code> | L170 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;耗时&lt;/div&gt;&lt;div&gt;${esc(dur)}&lt;/div&gt;&lt;/div&gt;</code> | `net.duration` | Duration |
| 14 | <code>活动连接</code> | L182 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;活动连接&lt;/div&gt;&lt;div style="font-size:18px;font-weight:600"&gt;${conns.length}&lt;/di</code> | `net.activeConns` | Active connections |
| 15 | <code>本机累计上传</code> | L183 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;本机累计上传&lt;/div&gt;&lt;div style="font-size:18px;font-weight:600;color:#22c55e"&gt;${f</code> | `net.totalUpload` | Total uploaded (this device) |
| 16 | <code>本机累计下载</code> | L184 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;本机累计下载&lt;/div&gt;&lt;div style="font-size:18px;font-weight:600;color:#60a5fa"&gt;${f</code> | `net.totalDownload` | Total downloaded (this device) |
| 17 | <code>列表内合计</code> | L185 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;列表内合计&lt;/div&gt;&lt;div style="font-size:18px;font-weight:600"&gt;${fmtBytes(up + do</code> | `net.listTotal` | Total in list |
| 18 | <code>刷新</code> | L188 | <code>&lt;button class="btn ghost" id="btn-conn-refresh" style="margin:0;flex:1;padding:10px;font-size:13px"&gt;刷新&lt;/button</code> | `common.refresh`（已存在） | Refresh |
| 19 | <code>断开全部</code> | L189, L255 | <code>&lt;button class="btn" id="btn-conn-killall" style="margin:0;flex:1;padding:10px;font-size:13px;background:#ef444</code> | `net.disconnectAll` | Close all |
| 20 | <code>加载中…</code> | L201, L331, L395, L403, L404 | <code>&lt;div id="conn-list"&gt;&lt;div class="spinner"&gt;加载中…&lt;/div&gt;&lt;/div&gt;`;</code> | `common.loading`（已存在） | Loading… |
| 21 | <code>当前没有活动连接</code> | L220 | <code>listEl.innerHTML = '&lt;div class="empty"&gt;当前没有活动连接&lt;/div&gt;';</code> | `net.noConns` | No active connections |
| 22 | <code>共</code> | L224, L297 | <code>if (statusEl) statusEl.textContent = status \|\| ('共 ' + conns.length + ' 条连接');</code> | `net.connCount`<br>↳ 插值片段 | {0} connections |
| 23 | <code>条连接</code> | L224 | <code>if (statusEl) statusEl.textContent = status \|\| ('共 ' + conns.length + ' 条连接');</code> | `net.connCount`<br>↳ 插值片段 | {0} connections |
| 24 | <code>断开中…</code> | L248 | <code>if (btn) { btn.disabled = true; btn.textContent = '断开中…'; }</code> | `net.disconnecting` | Closing… |
| 25 | <code>刷新中…</code> | L282 | <code>if (statusEl) statusEl.textContent = '刷新中…';</code> | `pull.refreshing`（已存在） | Refreshing… |
| 26 | <code>条 · 更新于</code> | L297 | <code>paint('共 ' + conns.length + ' 条 · 更新于 ' + p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds()))</code> | `net.updatedAt` | {0} connections · updated {1} |
| 27 | <code>重试</code> | L306, L361 | <code>esc(connState.error) + '&lt;/span&gt;&lt;br&gt;&lt;br&gt;&lt;button class="btn" id="btn-conn-retry"&gt;重试&lt;/button&gt;&lt;/div&gt;';</code> | `common.retry`（已存在） | Retry |
| 28 | <code>搜索规则类型 / 载荷 / 目标代理</code> | L327 | <code>[attr placeholder] &lt;input id="rule-q" placeholder="搜索规则类型 / 载荷 / 目标代理" value="${esc(ruleState.q)}"</code> | `net.ruleSearchPh` | Search rule type / payload / target proxy |
| 29 | <code>没有拿到规则</code> | L359 | <code>listEl.innerHTML = '&lt;div class="empty"&gt;没有拿到规则' +</code> | `net.noRules` | No rules returned |
| 30 | <code>没有匹配「</code> | L366 | <code>listEl.innerHTML = '&lt;div class="empty"&gt;没有匹配「' + esc(ruleState.q) + '」的规则&lt;/div&gt;';</code> | `net.noMatch`<br>↳ 插值片段 | No rules match “{0}” |
| 31 | <code>」的规则</code> | L366 | <code>listEl.innerHTML = '&lt;div class="empty"&gt;没有匹配「' + esc(ruleState.q) + '」的规则&lt;/div&gt;';</code> | `net.noMatch`<br>↳ 插值片段 | No rules match “{0}” |
| 32 | <code>目标</code> | L376 | <code>&lt;span style="color:var(--muted);flex-shrink:0"&gt;目标&lt;/span&gt;</code> | `net.target` | Target |
| 33 | <code>加载更多（还有</code> | L382 | <code>moreEl.innerHTML = '&lt;button class="btn ghost" id="btn-rule-more" style="margin-top:4px"&gt;加载更多（还有 ' +</code> | `net.loadMore`<br>↳ 插值片段 | Load more ({0} left) |
| 34 | <code>条）</code> | L383 | <code>(list.length - show.length) + ' 条）&lt;/button&gt;';</code> | `net.loadMore`<br>↳ 插值片段 | Load more ({0} left) |
| 35 | <code>已显示全部</code> | L390 | <code>moreEl.innerHTML = '&lt;div class="hint" style="text-align:center"&gt;已显示全部 ' + list.length + ' 条&lt;/div&gt;';</code> | `net.allShown`<br>↳ 插值片段 | All {0} shown |
| 36 | <code>条</code> | L390 | <code>moreEl.innerHTML = '&lt;div class="hint" style="text-align:center"&gt;已显示全部 ' + list.length + ' 条&lt;/div&gt;';</code> | `net.allShown`<br>↳ 插值片段 | All {0} shown |
| 37 | <code>共</code> | L396 | <code>: '共 ' + ruleState.all.length + ' 条规则，匹配 ' + list.length + ' 条';</code> | `net.ruleMatch`<br>↳ 插值片段 | {0} rules, {1} matched |
| 38 | <code>条规则，匹配</code> | L396 | <code>: '共 ' + ruleState.all.length + ' 条规则，匹配 ' + list.length + ' 条';</code> | `net.ruleMatch`<br>↳ 插值片段 | {0} rules, {1} matched |
| 39 | <code>条</code> | L396 | <code>: '共 ' + ruleState.all.length + ' 条规则，匹配 ' + list.length + ' 条';</code> | `net.ruleMatch`<br>↳ 插值片段 | {0} rules, {1} matched |
| 40 | <code>清空</code> | L451 | <code>&lt;button class="btn ghost" id="btn-log-clear" style="margin:0;flex:1;padding:10px;font-size:13px"&gt;清空&lt;/button&gt;</code> | `net.clear` | Clear |
| 41 | <code>重连</code> | L452 | <code>&lt;button class="btn ghost" id="btn-log-reconnect" style="margin:0;flex:1;padding:10px;font-size:13px"&gt;重连&lt;/butto</code> | `net.reconnect` | Reconnect |
| 42 | <code>继续</code> | L647 | <code>pauseBtn.textContent = logState.paused ? '继续' : '暂停';</code> | `net.resume` | Resume |
| 43 | <code>暂停</code> | L647 | <code>pauseBtn.textContent = logState.paused ? '继续' : '暂停';</code> | `net.pause` | Pause |
| 44 | <code>当前上行</code> | L689 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;当前上行&lt;/div&gt;</code> | `net.curUp` | Current up |
| 45 | <code>当前下行</code> | L691 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;当前下行&lt;/div&gt;</code> | `net.curDown` | Current down |
| 46 | <code>上行峰值</code> | L693 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;上行峰值&lt;/div&gt;</code> | `net.peakUp` | Peak up |
| 47 | <code>下行峰值</code> | L695 | <code>&lt;div&gt;&lt;div style="color:var(--muted)"&gt;下行峰值&lt;/div&gt;</code> | `net.peakDown` | Peak down |
| 48 | <code>重置峰值</code> | L700 | <code>&lt;button class="btn ghost" id="btn-tr-reset" style="width:auto;margin:0;padding:6px 12px;font-size:12px;border-</code> | `net.resetPeak` | Reset peaks |
| 49 | <code>上行</code> | L706 | <code>&lt;span&gt;&lt;span style="color:#22c55e"&gt;■&lt;/span&gt; 上行&lt;/span&gt;</code> | `net.up` | Up |
| 50 | <code>下行</code> | L707 | <code>&lt;span&gt;&lt;span style="color:#3b82f6"&gt;■&lt;/span&gt; 下行&lt;/span&gt;</code> | `net.down` | Down |
| 51 | <code>最近 60 秒</code> | L708 | <code>&lt;span&gt;最近 60 秒&lt;/span&gt;</code> | `net.last60s` | Last 60 s |
| 52 | <code>现在</code> | L813 | <code>ctx.fillText('现在', padL + plotW, h - 2);</code> | `net.now` | now |
| 53 | <code>连接</code> | L944 | <code>{ key: 'connections', label: '连接', icon: '🔗' },</code> | `net.tabConns` | Connections |
| 54 | <code>日志</code> | L946 | <code>{ key: 'logs', label: '日志', icon: '📜' },</code> | `net.tabLogs` | Logs |
| 55 | <code>流量</code> | L947 | <code>{ key: 'traffic', label: '流量', icon: '📈' },</code> | `net.tabTraffic` | Traffic |

### P1 — 提示 / toast / 帮助文案

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>准备中…</code> | L198 | <code>&lt;div class="hint" style="margin:0" id="conn-status"&gt;准备中…&lt;/div&gt;</code> | `net.preparing` | Preparing… |
| 2 | <code>每 3 秒自动刷新</code> | L199 | <code>&lt;div class="hint" style="margin:0"&gt;每 3 秒自动刷新&lt;/div&gt;</code> | `net.autoRefresh` | Auto-refreshes every 3 s |
| 3 | <code>已断开全部连接</code> | L250 | <code>.then(() =&gt; { if (alive(myGen)) toast('已断开全部连接'); })</code> | `net.allDisconnected` | All connections closed |
| 4 | <code>已断开该连接</code> | L265 | <code>.then(() =&gt; { if (alive(myGen)) toast('已断开该连接'); })</code> | `net.connDisconnected` | Connection closed |
| 5 | <code>正在连接…</code> | L454, L551, L699, L838 | <code>&lt;div class="hint" id="log-status" style="margin-top:8px"&gt;正在连接…&lt;/div&gt;</code> | `common.connecting` | Connecting… |
| 6 | <code>等待日志…</code> | L459, L606 | <code>&lt;div class="spinner"&gt;等待日志…&lt;/div&gt;</code> | `net.waitingLogs` | Waiting for logs… |
| 7 | <code>最多保留最近 500 条；暂停时仍在后台接收，点「继续」后补上。</code> | L461 | <code>&lt;div class="hint" style="margin-top:8px"&gt;最多保留最近 500 条；暂停时仍在后台接收，点「继续」后补上。&lt;/div&gt;`;</code> | `net.logBufferHint` | Keeps the latest 500 entries. It keeps receiving in the background while paused and catches up when you tap Resume. |
| 8 | <code>已连接 · 实时接收中</code> | L565 | <code>setLogStatus('已连接 · 实时接收中', '#22c55e');</code> | `net.logConnected` | Connected · receiving live |
| 9 | <code>连接出错，正在重试…</code> | L578, L875 | <code>setLogStatus('连接出错，正在重试…', '#ef4444');</code> | `net.reconnecting` | Connection error — retrying… |
| 10 | <code>连接已断开（重试 3 次失败），可点「重连」</code> | L585 | <code>setLogStatus('连接已断开（重试 3 次失败），可点「重连」', '#ef4444');</code> | `net.logDisconnected` | Disconnected (3 retries failed). Tap Reconnect. |
| 11 | <code>连接已断开，</code> | L590 | <code>setLogStatus('连接已断开，' + (logState.attempts) + '/3 秒后重连…', '#f59e0b');</code> | `net.reconnectIn`<br>↳ 插值片段 | Disconnected — reconnecting in {0}/3 s… |
| 12 | <code>/3 秒后重连…</code> | L590 | <code>setLogStatus('连接已断开，' + (logState.attempts) + '/3 秒后重连…', '#f59e0b');</code> | `net.reconnectIn`<br>↳ 插值片段 | Disconnected — reconnecting in {0}/3 s… |
| 13 | <code>日志级别切换为</code> | L628, L635 | <code>pushLog('info', '日志级别切换为 ' + logLabel(lv2));</code> | `net.logLevelChanged` | Log level set to {0} |
| 14 | <code>日志已清空</code> | L660 | <code>pushLog('info', '日志已清空');</code> | `net.logsCleared` | Logs cleared |
| 15 | <code>手动重连日志流…</code> | L671 | <code>pushLog('info', '手动重连日志流…');</code> | `net.manualReconnect` | Reconnecting the log stream… |
| 16 | <code>已连接 · 每秒采样</code> | L852 | <code>trafficSetStatus('已连接 · 每秒采样', '#22c55e');</code> | `net.trafficConnected` | Connected · sampling every second |
| 17 | <code>连接已断开（重试 3 次失败），请检查路由器是否在线</code> | L882 | <code>trafficSetStatus('连接已断开（重试 3 次失败），请检查路由器是否在线', '#ef4444');</code> | `net.trafficDisconnected` | Disconnected (3 retries failed) — check that the router is online |
| 18 | <code>连接已断开，2 秒后重连（</code> | L887 | <code>trafficSetStatus('连接已断开，2 秒后重连（' + trafficState.attempts + '/3）', '#f59e0b');</code> | `net.trafficReconnect`<br>↳ 插值片段 | Disconnected — reconnecting in 2 s ({0}/3) |
| 19 | <code>/3）</code> | L887 | <code>trafficSetStatus('连接已断开，2 秒后重连（' + trafficState.attempts + '/3）', '#f59e0b');</code> | `net.trafficReconnect`<br>↳ 插值片段 | Disconnected — reconnecting in 2 s ({0}/3) |
| 20 | <code>峰值已重置</code> | L930 | <code>toast('峰值已重置');</code> | `net.peakReset` | Peaks reset |

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>OCApp 未就绪</code> | L100 | <code>return Promise.reject(new Error('OCApp 未就绪'));</code> | `error.appNotReady` | App not ready |
| 2 | <code>OCApp.ws 不可用</code> | L107 | <code>throw new Error('OCApp.ws 不可用');</code> | `error.wsUnavailable` | OCApp.ws unavailable |
| 3 | <code>断开失败:</code> | L251, L266 | <code>.catch((e) =&gt; toast('断开失败: ' + e.message, 3000))</code> | `net.disconnectFailed` | Failed to close: {0} |
| 4 | <code>加载失败</code> | L303, L305, L309, L420 | <code>connState.error = e.message \|\| '加载失败';</code> | `common.loadFailed` | Failed to load |
| 5 | <code>加载失败:</code> | L310 | <code>if (manual) toast('加载失败: ' + connState.error, 3000);</code> | `common.loadFailedWith` | Failed to load: {0} |
| 6 | <code>规则加载失败:</code> | L422 | <code>toast('规则加载失败: ' + ruleState.error, 3000);</code> | `net.ruleLoadFailed` | Failed to load rules: {0} |
| 7 | <code>无法建立连接：</code> | L557, L844 | <code>setLogStatus('无法建立连接：' + e.message, '#ef4444');</code> | `net.cannotConnect` | Cannot connect: {0} |
| 8 | <code>日志连接失败，请检查路由器是否在线</code> | L586 | <code>toast('日志连接失败，请检查路由器是否在线', 3000);</code> | `net.logConnFailed` | Log connection failed — check that the router is online |
| 9 | <code>流量连接失败，请检查路由器是否在线</code> | L883 | <code>toast('流量连接失败，请检查路由器是否在线', 3000);</code> | `net.trafficConnFailed` | Traffic connection failed — check that the router is online |
| 10 | <code>OCApp 尚未初始化</code> | L987 | <code>toast('OCApp 尚未初始化', 2500);</code> | `error.appNotInit` | App not initialized yet |

## `page-sub.js`

共 117 处 / 去重 110 条 / 下表 112 行（同一文案在不同行归属不同 key 时拆成多行）。

### P0 — 用户必见（按钮 / 标签 / 状态 / 标题）

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>（空地址）</code> | L145 | <code>if (!s) return '（空地址）';</code> | `sub.emptyAddress` | (empty address) |
| 2 | <code>订阅</code> | L248 | <code>name: o.name \|\| ('订阅 ' + (i + 1)),</code> | `sub.defaultName` | Subscription {0} |
| 3 | <code>已用</code> | L318 | <code>out.push('已用 ' + fmtBytes(used) + ' / ' + fmtBytes(total) + '（' + pct.toFixed(1) + '%）');</code> | `sub.used`<br>↳ 插值片段 | Used {0} / {1} ({2}%) |
| 4 | <code>（</code> | L318 | <code>out.push('已用 ' + fmtBytes(used) + ' / ' + fmtBytes(total) + '（' + pct.toFixed(1) + '%）');</code> | `sub.used`<br>↳ 插值片段 | Used {0} / {1} ({2}%) |
| 5 | <code>%）</code> | L318 | <code>out.push('已用 ' + fmtBytes(used) + ' / ' + fmtBytes(total) + '（' + pct.toFixed(1) + '%）');</code> | `sub.used`<br>↳ 插值片段 | Used {0} / {1} ({2}%) |
| 6 | <code>已用</code> | L320 | <code>out.push('已用 ' + fmtBytes(used) + '（套餐未标总量）');</code> | `sub.noTotal`<br>↳ 插值片段 | Used {0} (plan has no total) |
| 7 | <code>（套餐未标总量）</code> | L320 | <code>out.push('已用 ' + fmtBytes(used) + '（套餐未标总量）');</code> | `sub.noTotal`<br>↳ 插值片段 | Used {0} (plan has no total) |
| 8 | <code>到期</code> | L326 | <code>var tail = '到期 ' + d;</code> | `sub.expires` | Expires {0} |
| 9 | <code>（已过期）</code> | L327 | <code>if (days &lt; 0) tail += '（已过期）';</code> | `sub.expired` | (expired) |
| 10 | <code>（剩</code> | L328 | <code>else if (days &lt;= 30) tail += '（剩 ' + days + ' 天）';</code> | `sub.daysLeft`<br>↳ 插值片段 | ({0} days left) |
| 11 | <code>天）</code> | L328 | <code>else if (days &lt;= 30) tail += '（剩 ' + days + ' 天）';</code> | `sub.daysLeft`<br>↳ 插值片段 | ({0} days left) |
| 12 | <code>无到期时间</code> | L331 | <code>out.push('无到期时间');</code> | `sub.noExpiry` | No expiry date |
| 13 | <code>该机场未提供用量信息</code> | L575 | <code>state.usage[i] = { loading: false, text: '该机场未提供用量信息' };</code> | `sub.noUsage` | This provider does not report usage |
| 14 | <code>个订阅</code> | L913 | <code>bits.push(state.subs.length + ' 个订阅');</code> | `sub.subCount` | {0} subscriptions |
| 15 | <code>个配置</code> | L914 | <code>bits.push(state.configs.length + ' 个配置');</code> | `sub.cfgCount` | {0} configs |
| 16 | <code>加载中…</code> | L915 | <code>if (state.loading) bits.push('加载中…');</code> | `common.loading`（已存在） | Loading… |
| 17 | <code>收起</code> | L919 | <code>(state.showSsh ? '收起' : 'SSH') +</code> | `sub.collapse` | Collapse |
| 18 | <code>订阅管理</code> | L925 | <code>'&lt;div style="font-weight:600;font-size:15px"&gt;订阅管理&lt;/div&gt;' +</code> | `sub.title` | Subscriptions |
| 19 | <code>刷新中…</code> | L932 | <code>(state.loading ? '刷新中…' : '刷新') +</code> | `pull.refreshing`（已存在） | Refreshing… |
| 20 | <code>刷新</code> | L932 | <code>(state.loading ? '刷新中…' : '刷新') +</code> | `common.refresh`（已存在） | Refresh |
| 21 | <code>修改 SSH 凭据</code> | L944 | <code>(canCancel ? '修改 SSH 凭据' : '需要 SSH 凭据') +</code> | `sub.editSsh` | Edit SSH credentials |
| 22 | <code>需要 SSH 凭据</code> | L944 | <code>(canCancel ? '修改 SSH 凭据' : '需要 SSH 凭据') +</code> | `sub.needSsh` | SSH credentials required |
| 23 | <code>SSH 用户名</code> | L948 | <code>'&lt;label&gt;SSH 用户名&lt;/label&gt;' +</code> | `sub.sshUser` | SSH username |
| 24 | <code>SSH 密码</code> | L951 | <code>'&lt;label&gt;SSH 密码&lt;/label&gt;' +</code> | `sub.sshPass` | SSH password |
| 25 | <code>路由器登录密码</code> | L952 | <code>[attr placeholder] '&lt;input id="ps-ssh-pass" type="password" placeholder="路由器登录密码"' +</code> | `sub.sshPassPh` | Router login password |
| 26 | <code>SSH 端口</code> | L954 | <code>'&lt;label&gt;SSH 端口&lt;/label&gt;' +</code> | `sub.sshPort` | SSH port |
| 27 | <code>保存并读取</code> | L957 | <code>'&lt;button class="btn" id="ps-ssh-save"&gt;保存并读取&lt;/button&gt;' +</code> | `sub.saveAndRead` | Save and load |
| 28 | <code>取消</code> | L958, L1005, L1018 | <code>(canCancel ? '&lt;button class="btn ghost" id="ps-ssh-cancel"&gt;取消&lt;/button&gt;' : '') +</code> | `common.cancel`（已存在） | Cancel |
| 29 | <code>编辑订阅</code> | L988 | <code>'&lt;div class="name"&gt;' + (isEdit ? '编辑订阅' : '新增订阅') + '&lt;/div&gt;' +</code> | `sub.editSub` | Edit subscription |
| 30 | <code>新增订阅</code> | L988 | <code>'&lt;div class="name"&gt;' + (isEdit ? '编辑订阅' : '新增订阅') + '&lt;/div&gt;' +</code> | `sub.addSub` | New subscription |
| 31 | <code>名称（字母 / 数字 / 下划线 / 短横线，1-32 位）</code> | L996 | <code>field('名称（字母 / 数字 / 下划线 / 短横线，1-32 位）', 'ps-f-name', f.name \|\| '', '例如 my-sub') +</code> | `sub.fieldName` | Name (letters / digits / underscore / hyphen, 1–32 chars) |
| 32 | <code>例如 my-sub</code> | L996 | <code>field('名称（字母 / 数字 / 下划线 / 短横线，1-32 位）', 'ps-f-name', f.name \|\| '', '例如 my-sub') +</code> | `sub.namePh` | e.g. my-sub |
| 33 | <code>订阅地址（http:// 或 https:// 开头）</code> | L997 | <code>field('订阅地址（http:// 或 https:// 开头）', 'ps-f-addr', f.address \|\| '', 'https://example.com/subscribe') +</code> | `sub.fieldAddress` | Subscription address (starts with http:// or https://) |
| 34 | <code>User-Agent（选填）</code> | L998 | <code>field('User-Agent（选填）', 'ps-f-ua', ua, DEFAULT_UA) +</code> | `sub.fieldUa` | User-Agent (optional) |
| 35 | <code>启用这条订阅</code> | L999 | <code>checkRow('ps-f-enabled', '启用这条订阅', !!f.enabled) +</code> | `sub.fieldEnabled` | Enable this subscription |
| 36 | <code>自动更新</code> | L1000 | <code>checkRow('ps-f-auto', '自动更新', !!f.autoUpdate) +</code> | `sub.fieldAutoUpdate` | Auto-update |
| 37 | <code>保存修改</code> | L1003 | <code>(busy ? '保存中…' : (isEdit ? '保存修改' : '保存并写入')) +</code> | `sub.saveEdit` | Save changes |
| 38 | <code>保存并写入</code> | L1003 | <code>(busy ? '保存中…' : (isEdit ? '保存修改' : '保存并写入')) +</code> | `sub.saveCreate` | Save and write |
| 39 | <code>确认删除</code> | L1016 | <code>'background:#ef4444;color:#fff"&gt;确认删除&lt;/button&gt;' +</code> | `sub.confirmDeleteBtn` | Confirm delete |
| 40 | <code>查询中…</code> | L1031, L1072 | <code>? (u.loading ? '查询中…' : u.text)</code> | `sub.querying` | Querying… |
| 41 | <code>点「用量」查询流量与到期时间</code> | L1032 | <code>: '点「用量」查询流量与到期时间';</code> | `sub.usageHint` | Tap Usage to fetch traffic and expiry |
| 42 | <code>状态未知</code> | L1034 | <code>var enabledText = s.enabled === null ? '状态未知' : (s.enabled ? '已启用' : '已停用');</code> | `sub.statusUnknown` | Status unknown |
| 43 | <code>已启用</code> | L1034 | <code>var enabledText = s.enabled === null ? '状态未知' : (s.enabled ? '已启用' : '已停用');</code> | `sub.enabled` | Enabled |
| 44 | <code>已停用</code> | L1034 | <code>var enabledText = s.enabled === null ? '状态未知' : (s.enabled ? '已启用' : '已停用');</code> | `sub.disabled` | Disabled |
| 45 | <code>自动更新未知</code> | L1035 | <code>var autoText = s.autoUpdate === null ? '自动更新未知' : (s.autoUpdate ? '自动更新 开' : '自动更新 关');</code> | `sub.autoUnknown` | Auto-update unknown |
| 46 | <code>自动更新 开</code> | L1035 | <code>var autoText = s.autoUpdate === null ? '自动更新未知' : (s.autoUpdate ? '自动更新 开' : '自动更新 关');</code> | `sub.autoOn` | Auto-update on |
| 47 | <code>自动更新 关</code> | L1035 | <code>var autoText = s.autoUpdate === null ? '自动更新未知' : (s.autoUpdate ? '自动更新 开' : '自动更新 关');</code> | `sub.autoOff` | Auto-update off |
| 48 | <code>编辑</code> | L1043 | <code>' style="margin:0;flex:1;padding:10px;font-size:14px"&gt;编辑&lt;/button&gt;' +</code> | `common.edit`（已存在） | Edit |
| 49 | <code>删除中…</code> | L1047 | <code>(delBusy ? '删除中…' : '删除') +</code> | `sub.deleting` | Deleting… |
| 50 | <code>删除</code> | L1047 | <code>(delBusy ? '删除中…' : '删除') +</code> | `common.delete`（已存在） | Delete |
| 51 | <code>更新中…</code> | L1068 | <code>(updBusy ? '更新中…' : '更新') +</code> | `sub.updating` | Updating… |
| 52 | <code>更新</code> | L1068 | <code>(updBusy ? '更新中…' : '更新') +</code> | `sub.update` | Update |
| 53 | <code>用量</code> | L1072 | <code>(useBusy ? '查询中…' : '用量') +</code> | `sub.usage` | Usage |
| 54 | <code>+ 新增订阅</code> | L1089 | <code>'+ 新增订阅' +</code> | `sub.addSubBtn` | + New subscription |
| 55 | <code>没有检测到订阅</code> | L1097 | <code>body = '&lt;div class="empty"&gt;没有检测到订阅&lt;br&gt;' +</code> | `sub.noSubs` | No subscriptions detected |
| 56 | <code>当前</code> | L1123 | <code>? '&lt;span class="tick"&gt;当前&lt;/span&gt;'</code> | `common.current` | Current |
| 57 | <code>切换中…</code> | L1126 | <code>(busy ? '切换中…' : '切换') +</code> | `common.switching` | Switching… |
| 58 | <code>切换</code> | L1126 | <code>(busy ? '切换中…' : '切换') +</code> | `common.switch` | Switch |
| 59 | <code>配置文件</code> | L1138 | <code>'&lt;div class="name"&gt;配置文件&lt;/div&gt;' +</code> | `sub.configFiles` | Config files |
| 60 | <code>当前：</code> | L1140 | <code>(cur ? '当前：' + esc(cur) : '当前：未指定（使用默认配置）') +</code> | `sub.currentIs` | Current: {0} |
| 61 | <code>当前：未指定（使用默认配置）</code> | L1140 | <code>(cur ? '当前：' + esc(cur) : '当前：未指定（使用默认配置）') +</code> | `sub.currentDefault` | Current: not specified (using the default config) |
| 62 | <code>宿主桥未就绪</code> | L1151 | <code>return '&lt;div class="empty"&gt;宿主桥未就绪&lt;br&gt;' +</code> | `sub.bridgeNotReadyTitle` | Host bridge not ready |
| 63 | <code>还没配置路由器</code> | L1156 | <code>return '&lt;div class="empty"&gt;还没配置路由器&lt;br&gt;&lt;br&gt;' +</code> | `common.noRouter` | No router configured yet |

### P1 — 提示 / toast / 帮助文案

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>已触发更新，内核会重启，约 5-30 秒</code> | L543 | <code>toast('已触发更新，内核会重启，约 5-30 秒', 3400);</code> | `sub.updateTriggered` | Update triggered — the core will restart, about 5–30 s |
| 2 | <code>已切换，内核重启中，约 5-20 秒</code> | L604 | <code>toast('已切换，内核重启中，约 5-20 秒', 3400);</code> | `sub.switched` | Switched — the core is restarting, about 5–20 s |
| 3 | <code>请填写 SSH 密码</code> | L625 | <code>if (!pass) { toast('请填写 SSH 密码', 2400); return; }</code> | `sub.needSshPass` | Enter the SSH password |
| 4 | <code>SSH 端口不合法</code> | L627 | <code>toast('SSH 端口不合法', 2400);</code> | `sub.badSshPort` | Invalid SSH port |
| 5 | <code>请先在「设置」里填好路由器地址</code> | L635 | <code>toast('请先在「设置」里填好路由器地址', 3000);</code> | `sub.needRouter` | Fill in the router address in Settings first |
| 6 | <code>SSH 凭据已保存</code> | L653 | <code>toast(saved ? 'SSH 凭据已保存' : '凭据仅本次会话有效（本地存储写入失败）', saved ? 1800 : 3200);</code> | `sub.sshSaved` | SSH credentials saved |
| 7 | <code>凭据仅本次会话有效（本地存储写入失败）</code> | L653 | <code>toast(saved ? 'SSH 凭据已保存' : '凭据仅本次会话有效（本地存储写入失败）', saved ? 1800 : 3200);</code> | `sub.sshSavedSession` | Credentials are valid for this session only (could not write local storage) |
| 8 | <code>请填写订阅名称</code> | L704 | <code>if (!name) return '请填写订阅名称';</code> | `sub.needName` | Enter a subscription name |
| 9 | <code>名称只允许字母、数字、下划线、短横线，长度 1-32 位</code> | L705 | <code>if (!NAME_RE.test(name)) return '名称只允许字母、数字、下划线、短横线，长度 1-32 位';</code> | `sub.nameInvalid` | Name may use letters, digits, underscore and hyphen, 1–32 characters |
| 10 | <code>请填写订阅地址</code> | L706 | <code>if (!addr) return '请填写订阅地址';</code> | `sub.needAddress` | Enter the subscription address |
| 11 | <code>User-Agent 太长了（最多 200 字符）</code> | L708 | <code>if (ua.length &gt; 200) return 'User-Agent 太长了（最多 200 字符）';</code> | `sub.uaTooLong` | User-Agent is too long (max 200 characters) |
| 12 | <code>已存在同名订阅：</code> | L713 | <code>if (String(state.subs[i].nameRaw \|\| '') === name) return '已存在同名订阅：' + name;</code> | `sub.dupName` | A subscription with this name already exists: {0} |
| 13 | <code>这条订阅已经不在了，先刷新一下列表</code> | L809 | <code>toast('这条订阅已经不在了，先刷新一下列表', 3000);</code> | `sub.subGone` | This subscription is gone — refresh the list first |
| 14 | <code>已保存：</code> | L849 | <code>toast((editing ? '已保存：' : '已新增：') + f.name, 2400);</code> | `sub.savedWith` | Saved: {0} |
| 15 | <code>已新增：</code> | L849 | <code>toast((editing ? '已保存：' : '已新增：') + f.name, 2400);</code> | `sub.addedWith` | Added: {0} |
| 16 | <code>确定删除订阅「</code> | L879 | <code>var ans = askConfirm('确定删除订阅「' + sub.name + '」？\n删掉后 OpenClash 里这条订阅就没了。');</code> | `sub.confirmDelete`<br>↳ 插值片段 | Delete subscription “{0}”? It will be removed from OpenClash. |
| 17 | <code>」？\n删掉后 OpenClash 里这条订阅就没了。</code> | L879 | <code>var ans = askConfirm('确定删除订阅「' + sub.name + '」？\n删掉后 OpenClash 里这条订阅就没了。');</code> | `sub.confirmDelete`<br>↳ 插值片段 | Delete subscription “{0}”? It will be removed from OpenClash. |
| 18 | <code>已取消删除</code> | L881 | <code>if (ans === false) { toast('已取消删除', 1600); return; }</code> | `sub.deleteCancelled` | Delete cancelled |
| 19 | <code>再点一次「确认删除」</code> | L884 | <code>toast('再点一次「确认删除」', 2400);</code> | `sub.confirmAgain` | Tap “Confirm delete” again |
| 20 | <code>已删除：</code> | L898 | <code>toast('已删除：' + sub.name, 2400);</code> | `sub.deletedWith` | Deleted: {0} |
| 21 | <code>订阅更新和配置切换要走 SSH 执行命令（9090 API 不提供这些功能），</code> | L946 | <code>'&lt;div class="hint"&gt;订阅更新和配置切换要走 SSH 执行命令（9090 API 不提供这些功能），' +</code> | `sub.sshWhy1` | Subscription updates and config switching run commands over SSH (the 9090 API does not offer them), |
| 22 | <code>所以先填一下路由器的登录账号。</code> | L947 | <code>'所以先填一下路由器的登录账号。&lt;/div&gt;' +</code> | `sub.sshWhy2` | so enter the router login account first. |
| 23 | <code>保存后立刻写进 OpenClash 的 config_subscribe</code> | L991 | <code>? '保存后立刻写进 OpenClash 的 config_subscribe'</code> | `sub.saveHintEdit` | Saves straight into OpenClash’s config_subscribe |
| 24 | <code>名称会同时作为 UCI 选项和下载后的文件名</code> | L992 | <code>: '名称会同时作为 UCI 选项和下载后的文件名') +</code> | `sub.saveHintCreate` | The name is used as both the UCI option and the downloaded file name |
| 25 | <code>保存中…</code> | L1003 | <code>(busy ? '保存中…' : (isEdit ? '保存修改' : '保存并写入')) +</code> | `common.saving` | Saving… |
| 26 | <code>确定删除这条订阅？删了就没有了。</code> | L1012 | <code>'&lt;div style="font-size:13px;color:#fca5a5"&gt;确定删除这条订阅？删了就没有了。&lt;/div&gt;' +</code> | `sub.confirmDeleteInline` | Delete this subscription? It cannot be undone. |
| 27 | <code>正在读取订阅列表…</code> | L1095 | <code>body = '&lt;div class="spinner"&gt;正在读取订阅列表…&lt;/div&gt;';</code> | `sub.loadingSubs` | Loading subscriptions… |
| 28 | <code>OpenClash 里还没有 config_subscribe 订阅项</code> | L1099 | <code>esc(state.subErr \|\| 'OpenClash 里还没有 config_subscribe 订阅项') +</code> | `sub.noSubsHint` | OpenClash has no config_subscribe entries yet |
| 29 | <code>正在读取配置文件…</code> | L1109 | <code>return '&lt;div class="spinner"&gt;正在读取配置文件…&lt;/div&gt;';</code> | `sub.loadingConfigs` | Loading config files… |
| 30 | <code>没有找到 /etc/openclash/config/*.yaml</code> | L1116 | <code>esc(state.cfgErr \|\| '没有找到 /etc/openclash/config/*.yaml') +</code> | `sub.noConfigs` | No files found in /etc/openclash/config/*.yaml |
| 31 | <code>缺少 window.OCApp.ssh</code> | L1152 | <code>'&lt;span style="font-size:12px"&gt;缺少 window.OCApp.ssh&lt;/span&gt;&lt;/div&gt;';</code> | `sub.bridgeMissingHint` | window.OCApp.ssh is missing |
| 32 | <code>请先在「设置」里填好路由器地址和 Dashboard Secret</code> | L1157 | <code>'&lt;span style="font-size:12px"&gt;请先在「设置」里填好路由器地址和 Dashboard Secret&lt;/span&gt;&lt;/div&gt;';</code> | `sub.noRouterHint` | Fill in the router address and Dashboard Secret in Settings first |

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>宿主桥未就绪（缺少 OCApp.ssh）</code> | L92 | <code>return Promise.reject(new Error('宿主桥未就绪（缺少 OCApp.ssh）'));</code> | `sub.bridgeNotReady` | Host bridge not ready (missing OCApp.ssh) |
| 2 | <code>SSH 无返回</code> | L95 | <code>if (!r \|\| typeof r !== 'object') throw new Error('SSH 无返回');</code> | `sub.sshNoResponse` | SSH returned nothing |
| 3 | <code>未知错误</code> | L101 | <code>if (!e) return '未知错误';</code> | `common.unknownError` | Unknown error |
| 4 | <code>命令退出码</code> | L410, L692 | <code>return { ok: false, info: null, err: e ? e.slice(0, 160) : ('命令退出码 ' + r.code) };</code> | `sub.exitCode`<br>↳ 插值片段 | Command exited with code {0} |
| 5 | <code>订阅列表：</code> | L492 | <code>errs.push('订阅列表：' + rs[0].err);</code> | `sub.subListErr` | Subscription list: {0} |
| 6 | <code>配置文件：</code> | L500 | <code>errs.push('配置文件：' + rs[1].err);</code> | `sub.configErr` | Config files: {0} |
| 7 | <code>；</code> | L505 | <code>if (errs.length) toast(errs.join('；'), 4200);</code> | `sub.errJoin` | ;  |
| 8 | <code>读取失败：</code> | L510 | <code>toast('读取失败：' + errText(e), 3600);</code> | `sub.readFailed` | Read failed: {0} |
| 9 | <code>触发更新失败：</code> | L547 | <code>toast('触发更新失败：' + errText(e), 3400);</code> | `sub.updateFailed` | Failed to trigger update: {0} |
| 10 | <code>读不到订阅地址（uci 里可能没有 address 项）</code> | L569 | <code>if (!url) throw new Error('读不到订阅地址（uci 里可能没有 address 项）');</code> | `sub.noAddress` | Cannot read the subscription address (the uci entry may have no address option) |
| 11 | <code>用量查询失败</code> | L579 | <code>text: '用量查询失败' + (res.err ? '：' + res.err : '')</code> | `sub.usageFailed`<br>↳ 插值片段 | Usage query failed{0} |
| 12 | <code>：</code> | L579 | <code>text: '用量查询失败' + (res.err ? '：' + res.err : '')</code> | `sub.usageFailed`<br>↳ 插值片段 | Usage query failed{0} |
| 13 | <code>用量查询失败：</code> | L583, L584 | <code>state.usage[i] = { loading: false, text: '用量查询失败：' + errText(e) };</code> | `sub.usageFailedWith` | Usage query failed: {0} |
| 14 | <code>切换失败：</code> | L607 | <code>toast('切换失败：' + errText(e), 3400);</code> | `common.switchFailed` | Switch failed: {0} |
| 15 | <code>：</code> | L692 | <code>throw new Error('命令退出码 ' + code + (msg ? '：' + msg.slice(0, 200) : ''));</code> | `sub.exitCode`<br>↳ 插值片段 | Command exited with code {0} |
| 16 | <code>保存失败：</code> | L854 | <code>toast('保存失败：' + errText(e), 4600);</code> | `common.saveFailed` | Save failed: {0} |
| 17 | <code>删除失败：</code> | L903 | <code>toast('删除失败：' + errText(e), 4200);</code> | `common.deleteFailed` | Delete failed: {0} |

## `page-settings.js`

共 115 处 / 去重 112 条 / 下表 113 行（同一文案在不同行归属不同 key 时拆成多行）。

### P0 — 用户必见（按钮 / 标签 / 状态 / 标题）

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>LuCI → 服务 → OpenClash → 插件设置 → 外部控制</code> | L9 | <code>const PH_SECRET = 'LuCI → 服务 → OpenClash → 插件设置 → 外部控制';</code> | `common.secretPath` | LuCI → Services → OpenClash → Plugin Settings → External Control |
| 2 | <code>路由器 root 密码</code> | L10 | <code>const PH_SSH_PASS = '路由器 root 密码';</code> | `settings.sshPassPh` | Router root password |
| 3 | <code>已保存，留空表示不修改</code> | L11 | <code>const PH_SAVED = '已保存，留空表示不修改';</code> | `settings.passSavedPh` | Saved — leave blank to keep it unchanged |
| 4 | <code>当前</code> | L104 | <code>${isActive ? '&lt;span style="font-size:11px;color:var(--green);flex-shrink:0"&gt;当前&lt;/span&gt;' : ''}</code> | `common.current` | Current |
| 5 | <code>切换</code> | L108 | <code>${isActive ? '' : '&lt;button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1" data-act=</code> | `common.switch` | Switch |
| 6 | <code>编辑</code> | L109 | <code>&lt;button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1" data-act="edit-router" data-</code> | `common.edit`（已存在） | Edit |
| 7 | <code>删除</code> | L110 | <code>&lt;button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1;color:var(--red)" data-act="d</code> | `common.delete`（已存在） | Delete |
| 8 | <code>配置导入 / 导出</code> | L119 | <code>&lt;div style="font-weight:600;margin-bottom:4px"&gt;配置导入 / 导出&lt;/div&gt;</code> | `settings.transferTitle` | Import / export config |
| 9 | <code>导出配置</code> | L122 | <code>&lt;button class="btn ghost" style="margin:0;flex:1" data-act="toggle-export"&gt;导出配置&lt;/button&gt;</code> | `settings.exportConfig` | Export config |
| 10 | <code>导入配置</code> | L123 | <code>&lt;button class="btn ghost" style="margin:0;flex:1" data-act="toggle-import"&gt;导入配置&lt;/button&gt;</code> | `settings.importConfig` | Import config |
| 11 | <code>导出文件：</code> | L125 | <code>${ui.lastExportPath ? '&lt;div class="hint"&gt;导出文件：&lt;code&gt;' + window.OCApp.esc(ui.lastExportPath) + '&lt;/code&gt;&lt;/div&gt;' </code> | `settings.exportedFile` | Exported file: |
| 12 | <code>导出密码（至少 8 位）</code> | L128 | <code>&lt;label&gt;导出密码（至少 8 位）&lt;/label&gt;</code> | `settings.exportPassword` | Export password (min. 8 characters) |
| 13 | <code>至少 8 位，导入时要用</code> | L129 | <code>[attr placeholder] &lt;input id="f-export-pass" type="password" placeholder="至少 8 位，导入时要用" value="${window.OCApp.esc(ui.exportPasswo</code> | `settings.exportPasswordPh` | At least 8 characters — you will need it to import |
| 14 | <code>生成加密文件</code> | L131 | <code>&lt;button class="btn" data-act="do-export" style="margin-top:8px"&gt;生成加密文件&lt;/button&gt;</code> | `settings.generateFile` | Generate encrypted file |
| 15 | <code>粘贴导出的 JSON</code> | L135 | <code>&lt;label&gt;粘贴导出的 JSON&lt;/label&gt;</code> | `settings.importJson` | Paste the exported JSON |
| 16 | <code>把 oc-export-xxx.json 的内容整段粘贴到这里</code> | L136 | <code>[attr placeholder] &lt;textarea id="f-import-json" placeholder="把 oc-export-xxx.json 的内容整段粘贴到这里" style="min-height:130px;resize:vert</code> | `settings.importJsonPh` | Paste the whole contents of oc-export-xxx.json here |
| 17 | <code>导出时用的密码</code> | L137 | <code>&lt;label&gt;导出时用的密码&lt;/label&gt;</code> | `settings.importPassword` | Password used at export |
| 18 | <code>导出时设的密码</code> | L138 | <code>[attr placeholder] &lt;input id="f-import-pass" type="password" placeholder="导出时设的密码" value="${window.OCApp.esc(ui.importPassword)}"</code> | `settings.importPasswordPh` | The password you set when exporting |
| 19 | <code>导入</code> | L139 | <code>&lt;button class="btn" data-act="do-import" style="margin-top:8px"&gt;导入&lt;/button&gt;</code> | `common.import` | Import |
| 20 | <code>节点故障自愈</code> | L148 | <code>&lt;div style="font-weight:600;margin-bottom:4px"&gt;节点故障自愈&lt;/div&gt;</code> | `settings.failoverTitle` | Node failover |
| 21 | <code>自动切换到备用节点</code> | L151 | <code>&lt;span&gt;自动切换到备用节点&lt;/span&gt;</code> | `settings.failoverToggle` | Switch to a backup node automatically |
| 22 | <code>深色</code> | L180 | <code>const THEME_OPTS = [['dark', '深色'], ['amoled', '纯黑'], ['soft', '柔和']];</code> | `settings.themeDark` | Dark |
| 23 | <code>纯黑</code> | L180 | <code>const THEME_OPTS = [['dark', '深色'], ['amoled', '纯黑'], ['soft', '柔和']];</code> | `settings.themeAmoled` | Pure black |
| 24 | <code>柔和</code> | L180 | <code>const THEME_OPTS = [['dark', '深色'], ['amoled', '纯黑'], ['soft', '柔和']];</code> | `settings.themeSoft` | Soft |
| 25 | <code>填充</code> | L181 | <code>const BTN_OPTS = [['filled', '填充'], ['outlined', '描边'], ['soft', '柔和'], ['ghost', '幽灵']];</code> | `settings.btnFilled` | Filled |
| 26 | <code>描边</code> | L181 | <code>const BTN_OPTS = [['filled', '填充'], ['outlined', '描边'], ['soft', '柔和'], ['ghost', '幽灵']];</code> | `settings.btnOutlined` | Outlined |
| 27 | <code>柔和</code> | L181 | <code>const BTN_OPTS = [['filled', '填充'], ['outlined', '描边'], ['soft', '柔和'], ['ghost', '幽灵']];</code> | `settings.btnSoft` | Soft |
| 28 | <code>幽灵</code> | L181 | <code>const BTN_OPTS = [['filled', '填充'], ['outlined', '描边'], ['soft', '柔和'], ['ghost', '幽灵']];</code> | `settings.btnGhost` | Ghost |
| 29 | <code>外观</code> | L190 | <code>&lt;div style="font-weight:600;margin-bottom:4px"&gt;外观&lt;/div&gt;</code> | `settings.appearanceTitle` | Appearance |
| 30 | <code>主题</code> | L192 | <code>&lt;label&gt;主题&lt;/label&gt;</code> | `settings.theme` | Theme |
| 31 | <code>按钮风格</code> | L194 | <code>&lt;label&gt;按钮风格&lt;/label&gt;</code> | `settings.btnStyle` | Button style |
| 32 | <code>路由器</code> | L201 | <code>&lt;div style="font-weight:600;margin-bottom:8px"&gt;路由器&lt;/div&gt;</code> | `settings.routersTitle` | Routers |
| 33 | <code>+ 添加路由器</code> | L203 | <code>&lt;button class="btn ghost" data-act="add-router" style="margin-top:4px"&gt;+ 添加路由器&lt;/button&gt;</code> | `settings.addRouter` | + Add router |
| 34 | <code>帮助</code> | L215 | <code>&lt;div style="font-weight:600;margin-bottom:8px"&gt;帮助&lt;/div&gt;</code> | `settings.helpTitle` | Help |
| 35 | <code>重新查看引导</code> | L217 | <code>&lt;button class="btn ghost" data-act="restart-onboarding"&gt;重新查看引导&lt;/button&gt;</code> | `settings.replayOnboarding` | Replay setup guide |
| 36 | <code>后端类型</code> | L221 | <code>&lt;label&gt;后端类型&lt;/label&gt;</code> | `settings.backendType` | Backend type |
| 37 | <code>Mihomo / Clash Meta（OpenClash / PassWall）</code> | L223 | <code>&lt;option value="mihomo"&gt;Mihomo / Clash Meta（OpenClash / PassWall）&lt;/option&gt;</code> | `settings.backendMihomo` | Mihomo / Clash Meta (OpenClash / PassWall) |
| 38 | <code>sing-box（未实现）</code> | L224 | <code>&lt;option value="singbox" disabled&gt;sing-box（未实现）&lt;/option&gt;</code> | `settings.backendSingbox` | sing-box (not implemented) |
| 39 | <code>AdGuard Home（未实现）</code> | L225 | <code>&lt;option value="adguard" disabled&gt;AdGuard Home（未实现）&lt;/option&gt;</code> | `settings.backendAdguard` | AdGuard Home (not implemented) |
| 40 | <code>路由器名称</code> | L228 | <code>&lt;label&gt;路由器名称&lt;/label&gt;</code> | `settings.routerName` | Router name |
| 41 | <code>比如「家里」「公司」（可留空）</code> | L229 | <code>[attr placeholder] &lt;input id="f-name" placeholder="比如「家里」「公司」（可留空）" value=""&gt;</code> | `settings.routerNamePh` | e.g. Home or Office (optional) |
| 42 | <code>Mihomo API 地址</code> | L230 | <code>&lt;label&gt;Mihomo API 地址&lt;/label&gt;</code> | `settings.apiAddress` | Mihomo API address |
| 43 | <code>端口</code> | L232, L243 | <code>&lt;label&gt;端口&lt;/label&gt;</code> | `common.port` | Port |
| 44 | <code>SSH（订阅管理需要）</code> | L239 | <code>&lt;div style="font-weight:600;margin-bottom:4px"&gt;SSH（订阅管理需要）&lt;/div&gt;</code> | `settings.sshTitle` | SSH (needed for subscriptions) |
| 45 | <code>用户名</code> | L241 | <code>&lt;label&gt;用户名&lt;/label&gt;</code> | `settings.username` | Username |
| 46 | <code>密码</code> | L245 | <code>&lt;label&gt;密码&lt;/label&gt;</code> | `settings.password` | Password |
| 47 | <code>常驻通知</code> | L250 | <code>&lt;div style="font-weight:600;margin-bottom:4px"&gt;常驻通知&lt;/div&gt;</code> | `settings.persistentNotif` | Persistent notification |
| 48 | <code>开启常驻通知</code> | L252 | <code>&lt;button class="btn ghost" data-act="start-monitor" style="margin-top:10px"&gt;开启常驻通知&lt;/button&gt;</code> | `settings.startNotif` | Turn on persistent notification |
| 49 | <code>关闭常驻通知</code> | L253 | <code>&lt;button class="btn ghost" data-act="stop-monitor"&gt;关闭常驻通知&lt;/button&gt;</code> | `settings.stopNotif` | Turn off persistent notification |
| 50 | <code>保存到当前路由器</code> | L256 | <code>&lt;button class="btn" data-act="save"&gt;保存到当前路由器&lt;/button&gt;</code> | `settings.saveToCurrent` | Save to current router |
| 51 | <code>测试连接</code> | L257 | <code>${window.OCApp.cfg ? '&lt;button class="btn ghost" data-act="test"&gt;测试连接&lt;/button&gt;' : ''}</code> | `settings.testConnection` | Test connection |
| 52 | <code>清除全部配置</code> | L258 | <code>${window.OCApp.cfg ? '&lt;button class="btn ghost" data-act="clear"&gt;清除全部配置&lt;/button&gt;' : ''}</code> | `settings.clearAll` | Clear all config |
| 53 | <code>Dashboard Secret 位置：LuCI →</code> | L261 | <code>&lt;div&gt; Dashboard Secret 位置：LuCI → &lt;code&gt;服务&lt;/code&gt; → &lt;code&gt;OpenClash&lt;/code&gt; → &lt;code&gt;插件设置&lt;/code&gt; → &lt;code&gt;外部控制&lt;/code&gt; 标签</code> | `settings.secretLocation` | Dashboard Secret location: LuCI → |
| 54 | <code>服务</code> | L261 | <code>Dashboard Secret 位置：LuCI → &lt;code&gt;服务&lt;/code&gt; → &lt;code&gt;OpenClash&lt;/code&gt; → &lt;code&gt;插件设置&lt;/code&gt; → &lt;code&gt;外部控制&lt;/code&gt; 标签</code> | `settings.luciServices` | Services |
| 55 | <code>插件设置</code> | L261 | <code>Dashboard Secret 位置：LuCI → &lt;code&gt;服务&lt;/code&gt; → &lt;code&gt;OpenClash&lt;/code&gt; → &lt;code&gt;插件设置&lt;/code&gt; → &lt;code&gt;外部控制&lt;/code&gt; 标签</code> | `settings.luciPluginSettings` | Plugin Settings |
| 56 | <code>外部控制</code> | L261 | <code>Dashboard Secret 位置：LuCI → &lt;code&gt;服务&lt;/code&gt; → &lt;code&gt;OpenClash&lt;/code&gt; → &lt;code&gt;插件设置&lt;/code&gt; → &lt;code&gt;外部控制&lt;/code&gt; 标签</code> | `settings.luciExternalControl` | External Control |
| 57 | <code>标签页 （英文界面叫 Dashboard Settings）。</code> | L261 | <code>Dashboard Secret 位置：LuCI → &lt;code&gt;服务&lt;/code&gt; → &lt;code&gt;OpenClash&lt;/code&gt; → &lt;code&gt;插件设置&lt;/code&gt; → &lt;code&gt;外部控制&lt;/code&gt; 标签</code> | `settings.luciTabSuffix` |  tab (called Dashboard Settings in the English UI). |
| 58 | <code>默认</code> | L334 | <code>name: typedName \|\| (target &amp;&amp; target.name) \|\| '默认',</code> | `common.default` | Default |

### P1 — 提示 / toast / 帮助文案

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>正在读取状态…</code> | L57 | <code>if (!ui.failoverLoaded) return '正在读取状态…';</code> | `settings.failoverLoading` | Reading status… |
| 2 | <code>需要先收藏节点：在「代理」页点节点卡片上的星标收藏，至少有 1 个收藏才能自动切换。</code> | L59 | <code>return '需要先收藏节点：在「代理」页点节点卡片上的星标收藏，至少有 1 个收藏才能自动切换。';</code> | `settings.failoverNoFav` | Favorite at least one node first: tap the star on a node card on the Proxy page. Auto-switch needs one favorite. |
| 3 | <code>已保存。开启下面的「常驻通知」后才会生效 —— 自动切换跑在常驻通知服务里。</code> | L62 | <code>return '已保存。开启下面的「常驻通知」后才会生效 —— 自动切换跑在常驻通知服务里。';</code> | `settings.failoverSavedHint` | Saved. Turn on Persistent notification below to activate it — auto-switch runs inside that service. |
| 4 | <code>已开启：每 30 秒探测一次当前节点，连续约 90 秒不可用就自动切到收藏的备用节点。</code> | L65 | <code>return '已开启：每 30 秒探测一次当前节点，连续约 90 秒不可用就自动切到收藏的备用节点。';</code> | `settings.failoverOn` | On: probes the current node every 30 s and switches to a favorite backup after ~90 s of failures. |
| 5 | <code>已关闭：节点挂了不会自动切，需要手动切换。</code> | L67 | <code>return '已关闭：节点挂了不会自动切，需要手动切换。';</code> | `settings.failoverOff` | Off: if the node dies you will have to switch manually. |
| 6 | <code>把全部路由器（含 Dashboard Secret 和 SSH 密码）加密导出成一个文件，换手机或重装后导回来。导出时设的密码就是导入时的钥匙。</code> | L120 | <code>&lt;div class="hint" style="margin-top:0"&gt;把全部路由器（含 Dashboard Secret 和 SSH 密码）加密导出成一个文件，换手机或重装后导回来。导出时设的密码就是导入时的钥匙</code> | `settings.transferHint` | Encrypts every router (including the Dashboard Secret and SSH password) into one file, so you can restore it on a new phone or after a reinstall. The password you set here is the key to import it. |
| 7 | <code>密码不保存在任何地方，忘了就解不开这个文件。</code> | L130 | <code>&lt;div class="hint" style="margin-top:6px"&gt;密码不保存在任何地方，忘了就解不开这个文件。&lt;/div&gt;</code> | `settings.exportPasswordHint` | The password is stored nowhere. If you forget it, the file cannot be opened. |
| 8 | <code>当前节点连续不可用时，自动切到收藏的备用节点，并在通知栏告诉你。默认关闭。</code> | L149 | <code>&lt;div class="hint" style="margin-top:0"&gt;当前节点连续不可用时，自动切到收藏的备用节点，并在通知栏告诉你。默认关闭。&lt;/div&gt;</code> | `settings.failoverHint` | When the current node keeps failing, switch to a favorite backup and tell you in the notification shade. Off by default. |
| 9 | <code>换主题和按钮风格立刻生效，退出 App 后保持。</code> | L191 | <code>&lt;div class="hint" style="margin-top:0"&gt;换主题和按钮风格立刻生效，退出 App 后保持。&lt;/div&gt;</code> | `settings.appearanceHint` | Theme and button style apply immediately and persist after you leave the app. |
| 10 | <code>还没有添加路由器</code> | L202 | <code>${routerList \|\| '&lt;div class="hint" style="margin:0 0 8px"&gt;还没有添加路由器&lt;/div&gt;'}</code> | `settings.noRouters` | No routers added yet |
| 11 | <code>第一次用？重新走一遍三步引导。</code> | L216 | <code>&lt;div class="hint" style="margin:0 0 10px"&gt;第一次用？重新走一遍三步引导。&lt;/div&gt;</code> | `settings.helpHint` | First time here? Walk through the three-step setup again. |
| 12 | <code>目前只支持 mihomo 内核。其他后端会在后续版本加入。</code> | L227 | <code>&lt;div class="hint" style="margin-top:6px"&gt;目前只支持 mihomo 内核。其他后端会在后续版本加入。&lt;/div&gt;</code> | `settings.backendHint` | Only the mihomo core is supported for now. Other backends will come in later releases. |
| 13 | <code>用于更新订阅、切换配置。不开这个功能可以不填。</code> | L240 | <code>&lt;div class="hint" style="margin-top:0"&gt;用于更新订阅、切换配置。不开这个功能可以不填。&lt;/div&gt;</code> | `settings.sshHint` | Used to update subscriptions and switch configs. Leave blank if you do not need it. |
| 14 | <code>在通知栏显示当前节点和实时速度，可以直接切节点。</code> | L251 | <code>&lt;div class="hint" style="margin-top:0"&gt;在通知栏显示当前节点和实时速度，可以直接切节点。&lt;/div&gt;</code> | `settings.notifHint` | Shows the current node and live speed in the notification shade, with quick node switching. |
| 15 | <code>密钥等同于密码，请勿泄露。本 App 的配置存在本机，不上传任何地方。</code> | L263 | <code>&lt;br&gt; 密钥等同于密码，请勿泄露。本 App 的配置存在本机，不上传任何地方。</code> | `settings.secretWarning` | The secret is as good as a password — do not share it. This app keeps its config on your device and uploads nothing. |
| 16 | <code>请填写路由器地址</code> | L278, L345 | <code>if (!host) { window.OCApp.toast('请填写路由器地址'); return; }</code> | `settings.fillAddress` | Enter the router address |
| 17 | <code>正在编辑的路由器已不存在，请重新选择</code> | L288 | <code>window.OCApp.toast('正在编辑的路由器已不存在，请重新选择', 4000);</code> | `settings.editingGone` | The router you were editing no longer exists — pick another one |
| 18 | <code>已保存</code> | L357 | <code>window.OCApp.toast('已保存');</code> | `common.saved` | Saved |
| 19 | <code>API 正常 · mihomo</code> | L368 | <code>window.OCApp.toast('API 正常 · mihomo ' + ((v &amp;&amp; v.version) \|\| '?'));</code> | `settings.apiOk` | API OK · mihomo {0} |
| 20 | <code>填写地址和密钥后点保存</code> | L446 | <code>window.OCApp.toast('填写地址和密钥后点保存');</code> | `settings.fillThenSave` | Fill in the address and secret, then tap Save |
| 21 | <code>已切换路由器</code> | L460 | <code>window.OCApp.toast('已切换路由器');</code> | `settings.routerSwitched` | Switched router |
| 22 | <code>删除这台路由器的配置？</code> | L468 | <code>if (!confirm('删除这台路由器的配置？')) return;</code> | `settings.confirmDeleteRouter` | Delete this router's config? |
| 23 | <code>已删除</code> | L472 | <code>window.OCApp.toast('已删除');</code> | `common.deleted` | Deleted |
| 24 | <code>已载入「</code> | L502 | <code>window.OCApp.toast('已载入「' + (r.displayName \|\| r.name \|\| r.host) + '」，改完点保存');</code> | `settings.loadedRouter`<br>↳ 插值片段 | Loaded “{0}” — edit and save |
| 25 | <code>」，改完点保存</code> | L502 | <code>window.OCApp.toast('已载入「' + (r.displayName \|\| r.name \|\| r.host) + '」，改完点保存');</code> | `settings.loadedRouter`<br>↳ 插值片段 | Loaded “{0}” — edit and save |
| 26 | <code>密码至少 8 位</code> | L547 | <code>if (password.length &lt; 8) { window.OCApp.toast('密码至少 8 位', 3000); return; }</code> | `settings.passTooShort` | Password must be at least 8 characters |
| 27 | <code>已导出到</code> | L557 | <code>window.OCApp.toast('已导出到 ' + (ui.lastExportPath \|\| '文件'), 6000);</code> | `settings.exportedTo`<br>↳ 插值片段 | Exported to {0} |
| 28 | <code>文件</code> | L557 | <code>window.OCApp.toast('已导出到 ' + (ui.lastExportPath \|\| '文件'), 6000);</code> | `settings.exportedTo`<br>↳ 插值片段 | Exported to {0} |
| 29 | <code>请先粘贴导出的 JSON</code> | L576 | <code>if (!json) { window.OCApp.toast('请先粘贴导出的 JSON', 3000); return; }</code> | `settings.pasteJsonFirst` | Paste the exported JSON first |
| 30 | <code>请输入导出时用的密码</code> | L577 | <code>if (!password) { window.OCApp.toast('请输入导出时用的密码', 3000); return; }</code> | `settings.enterPasswordFirst` | Enter the password used at export |
| 31 | <code>导入了</code> | L595 | <code>window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped + ' 条无效记录）' : ''), 3500);</code> | `settings.imported`<br>↳ 插值片段 | Imported {0} routers |
| 32 | <code>台路由器</code> | L595 | <code>window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped + ' 条无效记录）' : ''), 3500);</code> | `settings.imported`<br>↳ 插值片段 | Imported {0} routers |
| 33 | <code>（跳过</code> | L595 | <code>window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped + ' 条无效记录）' : ''), 3500);</code> | `settings.importedSkipped`<br>↳ 插值片段 | Imported {0} routers ({1} invalid records skipped) |
| 34 | <code>条无效记录）</code> | L595 | <code>window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped + ' 条无效记录）' : ''), 3500);</code> | `settings.importedSkipped`<br>↳ 插值片段 | Imported {0} routers ({1} invalid records skipped) |
| 35 | <code>文件里没有可导入的路由器</code> | L597 | <code>window.OCApp.toast('文件里没有可导入的路由器', 3500);</code> | `settings.nothingToImport` | No importable routers in this file |
| 36 | <code>已开启常驻通知</code> | L614 | <code>window.OCApp.toast('已开启常驻通知');</code> | `settings.notifStarted` | Persistent notification on |
| 37 | <code>当前环境不支持</code> | L616 | <code>window.OCApp.toast('当前环境不支持');</code> | `settings.notifUnsupported` | Not supported in this environment |
| 38 | <code>已关闭</code> | L628 | <code>window.OCApp.toast('已关闭');</code> | `settings.notifStopped` | Turned off |
| 39 | <code>已关闭自动切换</code> | L647 | <code>window.OCApp.toast('已关闭自动切换');</code> | `settings.failoverOffToast` | Auto-switch off |
| 40 | <code>已开启自动切换</code> | L649 | <code>window.OCApp.toast('已开启自动切换');</code> | `settings.failoverOnToast` | Auto-switch on |
| 41 | <code>已保存，开启常驻通知后生效</code> | L653 | <code>window.OCApp.toast('已保存，开启常驻通知后生效', 4000);</code> | `settings.failoverSavedNotif` | Saved — takes effect once the persistent notification is on |
| 42 | <code>确定清除全部配置？</code> | L681 | <code>if (!confirm('确定清除全部配置？')) return;</code> | `settings.confirmClearAll` | Clear all config? |
| 43 | <code>已清除</code> | L694 | <code>window.OCApp.toast('已清除');</code> | `common.cleared` | Cleared |

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>保存失败:</code> | L351 | <code>window.OCApp.toast('保存失败: ' + e.message, 3000);</code> | `common.saveFailed` | Save failed: {0} |
| 2 | <code>API 失败:</code> | L370 | <code>window.OCApp.toast('API 失败: ' + e.message, 3000);</code> | `settings.apiFailed` | API failed: {0} |
| 3 | <code>引导模块未加载</code> | L384 | <code>window.OCApp.toast('引导模块未加载');</code> | `settings.onboardingMissing` | Setup module not loaded |
| 4 | <code>切换失败:</code> | L462 | <code>} catch (e) { window.OCApp.toast('切换失败: ' + e.message); }</code> | `common.switchFailed` | Switch failed: {0} |
| 5 | <code>删除失败:</code> | L474 | <code>} catch (e) { window.OCApp.toast('删除失败: ' + e.message); }</code> | `common.deleteFailed` | Delete failed: {0} |
| 6 | <code>导出失败:</code> | L560 | <code>window.OCApp.toast('导出失败: ' + e.message, 4000);</code> | `settings.exportFailed` | Export failed: {0} |
| 7 | <code>导入失败:</code> | L601 | <code>window.OCApp.toast('导入失败: ' + e.message, 5000);</code> | `settings.importFailed` | Import failed: {0} |
| 8 | <code>开启失败:</code> | L618 | <code>} catch (e) { window.OCApp.toast('开启失败: ' + e.message); }</code> | `settings.startFailed` | Failed to start: {0} |
| 9 | <code>关闭失败:</code> | L630 | <code>} catch (e) { window.OCApp.toast('关闭失败: ' + e.message); }</code> | `settings.stopFailed` | Failed to stop: {0} |
| 10 | <code>设置失败:</code> | L658 | <code>window.OCApp.toast('设置失败: ' + e.message, 3000);</code> | `settings.setFailed` | Failed to save: {0} |

### 不翻译

| 内容 | 原因 |
|---|---|
| <code>简体中文</code> | 语言名永远用母语显示（旁边的 English 选项同理），不翻译 |
| <code>[OC] clearConfig 失败:</code> | console.log 日志 |

## `page-history.js`

共 35 处 / 去重 33 条 / 下表 33 行（同一文案在不同行归属不同 key 时拆成多行）。

### P0 — 用户必见（按钮 / 标签 / 状态 / 标题）

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>今天</code> | L27, L89 | <code>{ key: 'today', label: '今天', days: 1 },</code> | `history.today` | Today |
| 2 | <code>7天</code> | L28 | <code>{ key: '7d', label: '7天', days: 7 },</code> | `history.days7` | 7 days |
| 3 | <code>30天</code> | L29 | <code>{ key: '30d', label: '30天', days: 30 },</code> | `history.days30` | 30 days |
| 4 | <code>昨天</code> | L90 | <code>if (diff === 1) return '昨天';</code> | `history.yesterday` | Yesterday |
| 5 | <code>未知节点</code> | L223 | <code>node: String((it &amp;&amp; (it.node \|\| it.name)) \|\| '未知节点'),</code> | `history.unknownNode` | Unknown node |
| 6 | <code>未知域名</code> | L234 | <code>host: String((it &amp;&amp; (it.host \|\| it.domain \|\| it.name)) \|\| '未知域名'),</code> | `history.unknownHost` | Unknown domain |
| 7 | <code>行</code> | L385, L480 | <code>if (state.info &amp;&amp; num(state.info.rowCount)) bits.push(state.info.rowCount + ' 行');</code> | `history.rows` | {0} rows |
| 8 | <code>流量历史</code> | L389 | <code>&lt;div class="hist-title"&gt;流量历史&lt;/div&gt;</code> | `history.title` | Traffic history |
| 9 | <code>总览</code> | L398 | <code>&lt;div class="hist-cap"&gt;总览&lt;/div&gt;</code> | `history.overview` | Overview |
| 10 | <code>↑ 上传</code> | L401 | <code>&lt;div class="hist-k"&gt;↑ 上传&lt;/div&gt;</code> | `history.upload` | ↑ Upload |
| 11 | <code>↓ 下载</code> | L405 | <code>&lt;div class="hist-k"&gt;↓ 下载&lt;/div&gt;</code> | `history.download` | ↓ Download |
| 12 | <code>合计</code> | L409 | <code>&lt;div class="hist-foot"&gt;合计 ${formatBytes(s.upload + s.download)} · ${s.samples} 条连接记录&lt;/div&gt;</code> | `history.total`<br>↳ 含插值 | Total |
| 13 | <code>条连接记录</code> | L409 | <code>&lt;div class="hist-foot"&gt;合计 ${formatBytes(s.upload + s.download)} · ${s.samples} 条连接记录&lt;/div&gt;</code> | `history.connRecords`<br>↳ 含插值 | {0} connection records |
| 14 | <code>节点使用排行</code> | L428 | <code>&lt;div class="hist-cap"&gt;节点使用排行&lt;/div&gt;</code> | `history.nodeRanking` | Top nodes |
| 15 | <code>域名流量 Top</code> | L448 | <code>&lt;div class="hist-cap"&gt;域名流量 Top ${HOST_LIMIT}&lt;/div&gt;</code> | `history.hostTop`<br>↳ 含插值 | Top domains |
| 16 | <code>每日趋势</code> | L470 | <code>&lt;div class="hist-cap"&gt;每日趋势&lt;/div&gt;</code> | `history.dailyTrend` | Daily trend |
| 17 | <code>数据库</code> | L479 | <code>if (num(info.sizeBytes)) bits.push('数据库 ' + formatBytes(info.sizeBytes));</code> | `history.database` | Database |
| 18 | <code>最早采样</code> | L481 | <code>if (num(info.earliestSample)) bits.push('最早采样 ' + formatTime(info.earliestSample));</code> | `history.earliestSample` | Earliest sample |
| 19 | <code>刷新</code> | L490 | <code>&lt;button class="btn ghost" data-act="hist-refresh" style="margin:0;flex:1;padding:11px;font-size:13px"&gt;刷新&lt;/butt</code> | `common.refresh`（已存在） | Refresh |
| 20 | <code>⚠ 历史功能需要新版本的原生支持</code> | L499 | <code>&lt;div class="hist-warn"&gt;⚠ 历史功能需要新版本的原生支持&lt;/div&gt;</code> | `history.unsupported` | ⚠ History needs a newer version of the app |
| 21 | <code>还没有历史数据</code> | L514 | <code>&lt;div&gt; 还没有历史数据&lt;br&gt;</code> | `history.empty` | No history yet |
| 22 | <code>加载中…</code> | L525 | <code>if (state.loading &amp;&amp; !hasData()) return html + '&lt;div class="spinner"&gt;加载中…&lt;/div&gt;';</code> | `common.loading`（已存在） | Loading… |

### P1 — 提示 / toast / 帮助文案

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>采样完成：新增</code> | L353 | <code>let msg = '采样完成：新增 ' + nc + ' 条，更新 ' + uc + ' 条，流量 +' + formatBytes(delta);</code> | `history.sampleDone`<br>↳ 插值片段 | Sampled: {0} added, {1} updated, traffic +{2} |
| 2 | <code>条，更新</code> | L353 | <code>let msg = '采样完成：新增 ' + nc + ' 条，更新 ' + uc + ' 条，流量 +' + formatBytes(delta);</code> | `history.sampleDone`<br>↳ 插值片段 | Sampled: {0} added, {1} updated, traffic +{2} |
| 3 | <code>条，流量 +</code> | L353 | <code>let msg = '采样完成：新增 ' + nc + ' 条，更新 ' + uc + ' 条，流量 +' + formatBytes(delta);</code> | `history.sampleDone`<br>↳ 插值片段 | Sampled: {0} added, {1} updated, traffic +{2} |
| 4 | <code>，丢弃</code> | L354 | <code>if (dropped) msg += '，丢弃 ' + dropped;</code> | `history.sampleDropped` | , {0} dropped |
| 5 | <code>当前 App 还没有实现流量历史的桥接接口（historyByNode / historyByHost / historyByDay）。 升级 App 后这里会自动出现数据。</code> | L501 | <code>&lt;div&gt; 当前 App 还没有实现流量历史的桥接接口（historyByNode / historyByHost / historyByDay）。</code> | `history.unsupportedHint` | This app build does not implement the traffic-history bridge yet (historyByNode / historyByHost / historyByDay). Data will appear here after you upgrade. |
| 6 | <code>历史数据需要 App 在后台持续采样才会积累。</code> | L515 | <code>&lt;span style="font-size:12px"&gt;历史数据需要 App 在后台持续采样才会积累。&lt;/span&gt;</code> | `history.emptyHint` | History builds up while the app keeps sampling in the background. |

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>OCApp 未就绪</code> | L185 | <code>return Promise.reject(new Error('OCApp 未就绪'));</code> | `error.appNotReady` | App not ready |
| 2 | <code>调用失败</code> | L207 | <code>(e) =&gt; ({ ok: false, error: (e &amp;&amp; e.message) \|\| '调用失败' })</code> | `common.callFailed` | Call failed |
| 3 | <code>桥接调用失败</code> | L328 | <code>state.error = (e &amp;&amp; e.message) \|\| '桥接调用失败';</code> | `history.bridgeFailed` | Bridge call failed |
| 4 | <code>采样失败：</code> | L364 | <code>toast('采样失败：' + ((e &amp;&amp; e.message) \|\| '未知错误'), 3000);</code> | `history.sampleFailed` | Sampling failed: {0} |
| 5 | <code>未知错误</code> | L364 | <code>toast('采样失败：' + ((e &amp;&amp; e.message) \|\| '未知错误'), 3000);</code> | `common.unknownError` | Unknown error |

## `onboarding.js`

共 38 处 / 去重 36 条 / 下表 36 行（同一文案在不同行归属不同 key 时拆成多行）。

### P0 — 用户必见（按钮 / 标签 / 状态 / 标题）

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>第</code> | L149 | <code>return '&lt;div class="oc-step"&gt;第 ' + step + ' 步 / 共 3 步&lt;/div&gt;&lt;div class="oc-dots"&gt;' + dots + '&lt;/div&gt;';</code> | `onboarding.stepN`<br>↳ 插值片段 | Step {0} of {1} |
| 2 | <code>步 / 共 3 步</code> | L149 | <code>return '&lt;div class="oc-step"&gt;第 ' + step + ' 步 / 共 3 步&lt;/div&gt;&lt;div class="oc-dots"&gt;' + dots + '&lt;/div&gt;';</code> | `onboarding.stepN`<br>↳ 插值片段 | Step {0} of {1} |
| 3 | <code>OC 面板</code> | L156 | <code>+ '&lt;div class="oc-title"&gt;OC 面板&lt;/div&gt;'</code> | `app.title`（已存在） | OC Panel |
| 4 | <code>在手机上管理路由器上的</code> | L158 | <code>+ '&lt;p&gt;在手机上管理路由器上的 &lt;b&gt;OpenClash&lt;/b&gt;：切节点、看延迟、查连接、更新订阅。&lt;/p&gt;'</code> | `onboarding.hero1` | Manage your router's |
| 5 | <code>：切节点、看延迟、查连接、更新订阅。</code> | L158 | <code>+ '&lt;p&gt;在手机上管理路由器上的 &lt;b&gt;OpenClash&lt;/b&gt;：切节点、看延迟、查连接、更新订阅。&lt;/p&gt;'</code> | `onboarding.hero2` | : switch nodes, check latency, inspect connections, update subscriptions. |
| 6 | <code>不需要每次打开都登录 LuCI，配置只存在本机，不上传任何地方。</code> | L159 | <code>+ '&lt;p&gt;不需要每次打开都登录 LuCI，配置只存在本机，不上传任何地方。&lt;/p&gt;'</code> | `onboarding.hero3` | No more logging into LuCI every time. Your config stays on this device and is never uploaded. |
| 7 | <code>整个过程大约 1 分钟，现在开始吧。</code> | L160 | <code>+ '&lt;p&gt;整个过程大约 1 分钟，现在开始吧。&lt;/p&gt;'</code> | `onboarding.hero4` | It takes about a minute. Let's get started. |
| 8 | <code>开始设置</code> | L163 | <code>+ '&lt;div class="oc-actions"&gt;&lt;button class="btn" data-oc="next"&gt;开始设置&lt;/button&gt;&lt;/div&gt;';</code> | `onboarding.start` | Get started |
| 9 | <code>填地址和密钥</code> | L166 | <code>+ '&lt;div class="oc-title"&gt;填地址和密钥&lt;/div&gt;'</code> | `onboarding.step2Title` | Address &amp; secret |
| 10 | <code>地址就是路由器在局域网里的 IP，端口默认</code> | L168 | <code>+ '&lt;p&gt;地址就是路由器在局域网里的 IP，端口默认 &lt;b&gt;9090&lt;/b&gt;。&lt;/p&gt;'</code> | `onboarding.addrHint1` | The address is your router's LAN IP. The port defaults to |
| 11 | <code>。</code> | L168 | <code>+ '&lt;p&gt;地址就是路由器在局域网里的 IP，端口默认 &lt;b&gt;9090&lt;/b&gt;。&lt;/p&gt;'</code> | `onboarding.addrHint2` | . |
| 12 | <code>密钥在</code> | L169 | <code>+ '&lt;p&gt;密钥在 &lt;b&gt;LuCI → 服务 → OpenClash → 插件设置 → 外部控制&lt;/b&gt; 里找'</code> | `onboarding.secretHint1` | Find the secret in |
| 13 | <code>LuCI → 服务 → OpenClash → 插件设置 → 外部控制</code> | L169 | <code>+ '&lt;p&gt;密钥在 &lt;b&gt;LuCI → 服务 → OpenClash → 插件设置 → 外部控制&lt;/b&gt; 里找'</code> | `common.secretPath` | LuCI → Services → OpenClash → Plugin Settings → External Control |
| 14 | <code>里找</code> | L169 | <code>+ '&lt;p&gt;密钥在 &lt;b&gt;LuCI → 服务 → OpenClash → 插件设置 → 外部控制&lt;/b&gt; 里找'</code> | `onboarding.secretHint2` | . |
| 15 | <code>（英文界面叫 Dashboard Settings）。</code> | L170 | <code>+ '（英文界面叫 Dashboard Settings）。&lt;/p&gt;'</code> | `onboarding.secretHint3` | (called Dashboard Settings in the English UI). |
| 16 | <code>下面这两个框已经替你标出来了，填完点「下一步」。</code> | L171 | <code>+ '&lt;p&gt;下面这两个框已经替你标出来了，填完点「下一步」。&lt;/p&gt;'</code> | `onboarding.step2Hint` | Both fields are highlighted below — fill them in and tap Next. |
| 17 | <code>去设置页</code> | L175 | <code>+ '&lt;button class="btn ghost" data-oc="to-settings"&gt;去设置页&lt;/button&gt;'</code> | `onboarding.toSettings` | Open Settings |
| 18 | <code>下一步</code> | L176 | <code>+ '&lt;button class="btn" data-oc="next"&gt;下一步&lt;/button&gt;'</code> | `onboarding.next` | Next |
| 19 | <code>测一下连不连得上</code> | L179 | <code>body = '&lt;div class="oc-title"&gt;测一下连不连得上&lt;/div&gt;';</code> | `onboarding.step3Title` | Test the connection |
| 20 | <code>可以开始用了。切节点、看延迟都在「代理」页。</code> | L184 | <code>+ '&lt;div class="oc-body"&gt;&lt;p&gt;可以开始用了。切节点、看延迟都在「代理」页。&lt;/p&gt;&lt;/div&gt;';</code> | `onboarding.doneHint` | You are all set. Switch nodes and check latency on the Proxy page. |
| 21 | <code>点下面按钮，App 会拿刚填的地址和密钥连一次。</code> | L189 | <code>body += '&lt;div class="oc-body"&gt;&lt;p&gt;点下面按钮，App 会拿刚填的地址和密钥连一次。&lt;/p&gt;&lt;/div&gt;';</code> | `onboarding.testHint` | Tap the button below and the app will connect once with the address and secret you just entered. |
| 22 | <code>进入代理页</code> | L193, L199 | <code>actions = '&lt;div class="oc-actions"&gt;&lt;button class="btn" data-oc="done"&gt;进入代理页&lt;/button&gt;&lt;/div&gt;';</code> | `onboarding.gotoProxy` | Go to Proxy |
| 23 | <code>跳过</code> | L195 | <code>actions = '&lt;div class="oc-actions"&gt;&lt;button class="btn ghost" data-oc="skip"&gt;跳过&lt;/button&gt;&lt;/div&gt;';</code> | `onboarding.skip` | Skip |
| 24 | <code>重试</code> | L198 | <code>+ '&lt;button class="btn ghost" data-oc="retry"&gt;重试&lt;/button&gt;'</code> | `common.retry`（已存在） | Retry |
| 25 | <code>跳过引导</code> | L201, L213 | <code>+ '&lt;div class="oc-actions"&gt;&lt;button class="btn ghost" data-oc="skip"&gt;跳过引导&lt;/button&gt;&lt;/div&gt;';</code> | `onboarding.skipAll` | Skip setup |
| 26 | <code>默认</code> | L292 | <code>name: (active &amp;&amp; active.name) \|\| '默认',</code> | `common.default` | Default |

### P1 — 提示 / toast / 帮助文案

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>正在连接…</code> | L181 | <code>body += '&lt;div class="oc-busy"&gt;&lt;span class="sw-spin"&gt;&lt;/span&gt;正在连接…&lt;/div&gt;';</code> | `common.connecting` | Connecting… |
| 2 | <code>连上了，mihomo</code> | L364 | <code>stateMsg = '连上了，mihomo ' + ver;</code> | `onboarding.connectedAs` | Connected — mihomo {0} |
| 3 | <code>先填一下路由器地址</code> | L393 | <code>toast('先填一下路由器地址', 2200);</code> | `onboarding.fillAddressFirst` | Enter the router address first |

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>❌ 连不上，检查地址 / 端口 / 密钥</code> | L186 | <code>body += '&lt;div class="oc-err"&gt;❌ 连不上，检查地址 / 端口 / 密钥&lt;/div&gt;'</code> | `onboarding.connFailed` | ❌ Cannot connect — check the address / port / secret |
| 2 | <code>App 还没准备好，稍后再试</code> | L331 | <code>stateMsg = 'App 还没准备好，稍后再试';</code> | `onboarding.appNotReady` | The app is not ready yet — try again shortly |
| 3 | <code>连接超时（8 秒）。路由器没响应，或者地址不对</code> | L344 | <code>stateMsg = '连接超时（8 秒）。路由器没响应，或者地址不对';</code> | `onboarding.connTimeout` | Connection timed out (8 s). The router did not respond, or the address is wrong. |
| 4 | <code>返回了空版本号，密钥可能不对</code> | L358 | <code>stateMsg = '返回了空版本号，密钥可能不对';</code> | `onboarding.emptyVersion` | Got an empty version — the secret may be wrong |
| 5 | <code>未知错误</code> | L373 | <code>stateMsg = (e &amp;&amp; e.message) \|\| '未知错误';</code> | `common.unknownError` | Unknown error |

### 不翻译

| 内容 | 原因 |
|---|---|
| <code>[OC 引导]</code> | console.log 日志前缀 |
| <code>[OC 引导] 保存到原生失败:</code> | console.log 日志 |

## `app.js`

共 12 处 / 去重 11 条 / 下表 11 行（同一文案在不同行归属不同 key 时拆成多行）。

### P2 — 错误消息

| # | 原文 | 出现位置 | 上下文（HTML 片段 / 源码行） | 建议 key | 建议英文 |
|---|---|---|---|---|---|
| 1 | <code>未配置路由器</code> | L271, L312 | <code>if (!cfg) throw new Error('未配置路由器');</code> | `error.noRouter` | No router configured |
| 2 | <code>连不上</code> | L283 | <code>throw new Error('连不上 ' + cfg.host + ':' + cfg.port + '（检查地址、密钥、是否在局域网）');</code> | `error.cannotConnect` | Cannot reach {0} |
| 3 | <code>（检查地址、密钥、是否在局域网）</code> | L283 | <code>throw new Error('连不上 ' + cfg.host + ':' + cfg.port + '（检查地址、密钥、是否在局域网）');</code> | `error.checkHint` | (check the address, secret, and LAN) |
| 4 | <code>原生桥不可用</code> | L335 | <code>reject(new Error('原生桥不可用'));</code> | `error.bridgeUnavailable` | Native bridge unavailable |
| 5 | <code>调用失败</code> | L340 | <code>if (data.ok === false) reject(new Error(data.error \|\| '调用失败'));</code> | `common.callFailed` | Call failed |
| 6 | <code>原生桥不可用（请在 App 内打开，浏览器里无法执行 SSH）</code> | L381 | <code>reject(new Error('原生桥不可用（请在 App 内打开，浏览器里无法执行 SSH）'));</code> | `error.sshNeedsApp` | Native bridge unavailable (open in the App — SSH cannot run in a browser) |
| 7 | <code>未配置 SSH 密码</code> | L385 | <code>reject(new Error('未配置 SSH 密码'));</code> | `error.sshPasswordMissing` | SSH password not configured |
| 8 | <code>SSH 超时</code> | L391 | <code>reject(new Error('SSH 超时'));</code> | `error.sshTimeout` | SSH timed out |
| 9 | <code>SSH 执行失败</code> | L396 | <code>else reject(new Error(data.error \|\| 'SSH 执行失败'));</code> | `error.sshExecFailed` | SSH command failed |

### 不翻译

| 内容 | 原因 |
|---|---|
| <code>[OC] 桥接未覆盖</code> | console.warn 日志 |
| <code>，降级 fetch 直连</code> | console.warn 日志（同一句的后半段） |

## 带插值的字符串（需要特殊处理）

这些字符串现在是「字符串 + 变量 + 字符串」的拼接，必须合并成一条带 `{0}` 的 key，
否则英文语序会错（英文数字在前、单位在后）。

| 原文（合并后） | 位置 | 插值 | 建议 key | 建议英文 |
|---|---|---|---|---|
| `收藏失败: {0}` | `page-proxy.js` L102 | <code>window.OCApp.toast('收藏失败: ' + e.message);</code> | `proxy.favFailed` | Failed to favorite: {0} |
| `加载失败: {0}` | `page-proxy.js` L343 | <code>window.OCApp.toast('加载失败: ' + e.message, 3000);</code> | `common.loadFailedWith` | Failed to load: {0} |
| `已切换到 {0}` | `page-proxy.js` L363 | <code>window.OCApp.toast('已切换到 ' + node);</code> | `proxy.switchedTo` | Switched to {0} |
| `切换失败: {0}` | `page-proxy.js` L368 | <code>window.OCApp.toast('切换失败: ' + e.message, 3000);</code> | `common.switchFailed` | Switch failed: {0} |
| `${g.all.length} 个节点` | `page-proxy.js` L418 | <code>&lt;div class="now"&gt;${window.OCApp.esc(g.now)} · ${g.all.length} 个节点&lt;/div</code> | `proxy.nodeCount` | {0} nodes |
| `共 {0} 条连接` | `page-net.js` L224, L297 | <code>if (statusEl) statusEl.textContent = status \|\| ('共 ' + conns.length + </code> | `net.connCount` | {0} connections |
| `断开失败: {0}` | `page-net.js` L251, L266 | <code>.catch((e) =&gt; toast('断开失败: ' + e.message, 3000))</code> | `net.disconnectFailed` | Failed to close: {0} |
| `共 {0} 条 · 更新于 {1}` | `page-net.js` L297 | <code>paint('共 ' + conns.length + ' 条 · 更新于 ' + p(d.getHours()) + ':' + p(d.</code> | `net.updatedAt` | {0} connections · updated {1} |
| `没有匹配「{0}」的规则` | `page-net.js` L366 | <code>listEl.innerHTML = '&lt;div class="empty"&gt;没有匹配「' + esc(ruleState.q) + '」的</code> | `net.noMatch` | No rules match “{0}” |
| `加载更多（还有 {0} 条）` | `page-net.js` L382 | <code>moreEl.innerHTML = '&lt;button class="btn ghost" id="btn-rule-more" style</code> | `net.loadMore` | Load more ({0} left) |
| `已显示全部 {0} 条` | `page-net.js` L390 | <code>moreEl.innerHTML = '&lt;div class="hint" style="text-align:center"&gt;已显示全部 </code> | `net.allShown` | All {0} shown |
| `共 {0} 条规则，匹配 {1} 条` | `page-net.js` L396 | <code>: '共 ' + ruleState.all.length + ' 条规则，匹配 ' + list.length + ' 条';</code> | `net.ruleMatch` | {0} rules, {1} matched |
| `规则加载失败: {0}` | `page-net.js` L422 | <code>toast('规则加载失败: ' + ruleState.error, 3000);</code> | `net.ruleLoadFailed` | Failed to load rules: {0} |
| `无法建立连接：{0}` | `page-net.js` L557, L844 | <code>setLogStatus('无法建立连接：' + e.message, '#ef4444');</code> | `net.cannotConnect` | Cannot connect: {0} |
| `连接已断开，{0}/3 秒后重连…` | `page-net.js` L590 | <code>setLogStatus('连接已断开，' + (logState.attempts) + '/3 秒后重连…', '#f59e0b');</code> | `net.reconnectIn` | Disconnected — reconnecting in {0}/3 s… |
| `日志级别切换为 {0}` | `page-net.js` L628, L635 | <code>pushLog('info', '日志级别切换为 ' + logLabel(lv2));</code> | `net.logLevelChanged` | Log level set to {0} |
| `连接已断开，2 秒后重连（{0}/3）` | `page-net.js` L887 | <code>trafficSetStatus('连接已断开，2 秒后重连（' + trafficState.attempts + '/3）', '#f5</code> | `net.trafficReconnect` | Disconnected — reconnecting in 2 s ({0}/3) |
| `已用 {0} / {1}（{2}%）` | `page-sub.js` L318 | <code>out.push('已用 ' + fmtBytes(used) + ' / ' + fmtBytes(total) + '（' + pct.</code> | `sub.used` | Used {0} / {1} ({2}%) |
| `已用 {0}（套餐未标总量）` | `page-sub.js` L320 | <code>out.push('已用 ' + fmtBytes(used) + '（套餐未标总量）');</code> | `sub.noTotal` | Used {0} (plan has no total) |
| `到期 {0}` | `page-sub.js` L326 | <code>var tail = '到期 ' + d;</code> | `sub.expires` | Expires {0} |
| `（剩 {0} 天）` | `page-sub.js` L328 | <code>else if (days &lt;= 30) tail += '（剩 ' + days + ' 天）';</code> | `sub.daysLeft` | ({0} days left) |
| `命令退出码 {0}` | `page-sub.js` L410, L692 | <code>return { ok: false, info: null, err: e ? e.slice(0, 160) : ('命令退出码 ' +</code> | `sub.exitCode` | Command exited with code {0} |
| `订阅列表：{0}` | `page-sub.js` L492 | <code>errs.push('订阅列表：' + rs[0].err);</code> | `sub.subListErr` | Subscription list: {0} |
| `配置文件：{0}` | `page-sub.js` L500 | <code>errs.push('配置文件：' + rs[1].err);</code> | `sub.configErr` | Config files: {0} |
| `读取失败：{0}` | `page-sub.js` L510 | <code>toast('读取失败：' + errText(e), 3600);</code> | `sub.readFailed` | Read failed: {0} |
| `已触发更新，内核会重启，约 5-30 秒` | `page-sub.js` L543 | <code>toast('已触发更新，内核会重启，约 5-30 秒', 3400);</code> | `sub.updateTriggered` | Update triggered — the core will restart, about 5–30 s |
| `触发更新失败：{0}` | `page-sub.js` L547 | <code>toast('触发更新失败：' + errText(e), 3400);</code> | `sub.updateFailed` | Failed to trigger update: {0} |
| `用量查询失败{0}`（{0} 为 `：xxx`） | `page-sub.js` L579 | <code>text: '用量查询失败' + (res.err ? '：' + res.err : '')</code> | `sub.usageFailed` | Usage query failed{0} |
| `用量查询失败：{0}` | `page-sub.js` L583, L584 | <code>state.usage[i] = { loading: false, text: '用量查询失败：' + errText(e) };</code> | `sub.usageFailedWith` | Usage query failed: {0} |
| `已切换，内核重启中，约 5-20 秒` | `page-sub.js` L604 | <code>toast('已切换，内核重启中，约 5-20 秒', 3400);</code> | `sub.switched` | Switched — the core is restarting, about 5–20 s |
| `已存在同名订阅：{0}` | `page-sub.js` L713 | <code>if (String(state.subs[i].nameRaw \|\| '') === name) return '已存在同名订阅：' + </code> | `sub.dupName` | A subscription with this name already exists: {0} |
| `已保存：{0}` | `page-sub.js` L849 | <code>toast((editing ? '已保存：' : '已新增：') + f.name, 2400);</code> | `sub.savedWith` | Saved: {0} |
| `已新增：{0}` | `page-sub.js` L849 | <code>toast((editing ? '已保存：' : '已新增：') + f.name, 2400);</code> | `sub.addedWith` | Added: {0} |
| `保存失败: {0}` | `page-sub.js` L854 | <code>toast('保存失败：' + errText(e), 4600);</code> | `common.saveFailed` | Save failed: {0} |
| `确定删除订阅「{0}」？\n删掉后 OpenClash 里这条订阅就没了。` | `page-sub.js` L879 | <code>var ans = askConfirm('确定删除订阅「' + sub.name + '」？\n删掉后 OpenClash 里这条订阅就没</code> | `sub.confirmDelete` | Delete subscription “{0}”? It will be removed from OpenClash. |
| `已删除：{0}` | `page-sub.js` L898 | <code>toast('已删除：' + sub.name, 2400);</code> | `sub.deletedWith` | Deleted: {0} |
| `删除失败: {0}` | `page-sub.js` L903 | <code>toast('删除失败：' + errText(e), 4200);</code> | `common.deleteFailed` | Delete failed: {0} |
| `{0} 个订阅` | `page-sub.js` L913 | <code>bits.push(state.subs.length + ' 个订阅');</code> | `sub.subCount` | {0} subscriptions |
| `{0} 个配置` | `page-sub.js` L914 | <code>bits.push(state.configs.length + ' 个配置');</code> | `sub.cfgCount` | {0} configs |
| `当前：{0}` | `page-sub.js` L1140 | <code>(cur ? '当前：' + esc(cur) : '当前：未指定（使用默认配置）') +</code> | `sub.currentIs` | Current: {0} |
| `请填写路由器地址` | `page-settings.js` L278, L345 | <code>if (!host) { window.OCApp.toast('请填写路由器地址'); return; }</code> | `settings.fillAddress` | Enter the router address |
| `API 正常 · mihomo {0}` | `page-settings.js` L368 | <code>window.OCApp.toast('API 正常 · mihomo ' + ((v &amp;&amp; v.version) \|\| '?'));</code> | `settings.apiOk` | API OK · mihomo {0} |
| `API 失败: {0}` | `page-settings.js` L370 | <code>window.OCApp.toast('API 失败: ' + e.message, 3000);</code> | `settings.apiFailed` | API failed: {0} |
| `已载入「{0}」，改完点保存` | `page-settings.js` L502 | <code>window.OCApp.toast('已载入「' + (r.displayName \|\| r.name \|\| r.host) + '」，改</code> | `settings.loadedRouter` | Loaded “{0}” — edit and save |
| `已导出到 {0}` | `page-settings.js` L557 | <code>window.OCApp.toast('已导出到 ' + (ui.lastExportPath \|\| '文件'), 6000);</code> | `settings.exportedTo` | Exported to {0} |
| `导出失败: {0}` | `page-settings.js` L560 | <code>window.OCApp.toast('导出失败: ' + e.message, 4000);</code> | `settings.exportFailed` | Export failed: {0} |
| `导入了 {0} 台路由器` | `page-settings.js` L595 | <code>window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped </code> | `settings.imported` | Imported {0} routers |
| `导入了 {0} 台路由器（跳过 {1} 条无效记录）` | `page-settings.js` L595 | <code>window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped </code> | `settings.importedSkipped` | Imported {0} routers ({1} invalid records skipped) |
| `导入失败: {0}` | `page-settings.js` L601 | <code>window.OCApp.toast('导入失败: ' + e.message, 5000);</code> | `settings.importFailed` | Import failed: {0} |
| `开启失败: {0}` | `page-settings.js` L618 | <code>} catch (e) { window.OCApp.toast('开启失败: ' + e.message); }</code> | `settings.startFailed` | Failed to start: {0} |
| `关闭失败: {0}` | `page-settings.js` L630 | <code>} catch (e) { window.OCApp.toast('关闭失败: ' + e.message); }</code> | `settings.stopFailed` | Failed to stop: {0} |
| `设置失败: {0}` | `page-settings.js` L658 | <code>window.OCApp.toast('设置失败: ' + e.message, 3000);</code> | `settings.setFailed` | Failed to save: {0} |
| `采样完成：新增 {0} 条，更新 {1} 条，流量 +{2}` | `page-history.js` L353 | <code>let msg = '采样完成：新增 ' + nc + ' 条，更新 ' + uc + ' 条，流量 +' + formatBytes(de</code> | `history.sampleDone` | Sampled: {0} added, {1} updated, traffic +{2} |
| `，丢弃 {0}` | `page-history.js` L354 | <code>if (dropped) msg += '，丢弃 ' + dropped;</code> | `history.sampleDropped` | , {0} dropped |
| `采样失败：{0}` | `page-history.js` L364 | <code>toast('采样失败：' + ((e &amp;&amp; e.message) \|\| '未知错误'), 3000);</code> | `history.sampleFailed` | Sampling failed: {0} |
| `{0} 行` | `page-history.js` L385, L480 | <code>if (state.info &amp;&amp; num(state.info.rowCount)) bits.push(state.info.rowCo</code> | `history.rows` | {0} rows |
| <code>合计</code> | `page-history.js` L409 | <code>&lt;div class="hist-foot"&gt;合计 ${formatBytes(s.upload + s.download)} · ${s.</code> | `history.total` | Total |
| `{0} 条连接记录` | `page-history.js` L409 | <code>&lt;div class="hist-foot"&gt;合计 ${formatBytes(s.upload + s.download)} · ${s.</code> | `history.connRecords` | {0} connection records |
| <code>域名流量 Top</code> | `page-history.js` L448 | <code>&lt;div class="hist-cap"&gt;域名流量 Top ${HOST_LIMIT}&lt;/div&gt;</code> | `history.hostTop` | Top domains |
| `第 {0} 步 / 共 {1} 步` | `onboarding.js` L149 | <code>return '&lt;div class="oc-step"&gt;第 ' + step + ' 步 / 共 3 步&lt;/div&gt;&lt;div class=</code> | `onboarding.stepN` | Step {0} of {1} |
| `连上了，mihomo {0}` | `onboarding.js` L364 | <code>stateMsg = '连上了，mihomo ' + ver;</code> | `onboarding.connectedAs` | Connected — mihomo {0} |
| `连不上 ${host}:${port}（检查地址、密钥、是否在局域网）` | `app.js` L283 | <code>throw new Error('连不上 ' + cfg.host + ':' + cfg.port + '（检查地址、密钥、是否在局域网）</code> | `error.cannotConnect` | Cannot reach {0} |

共 62 条（去重后 60 个 key）。

## 重复出现的字符串（用同一个 key）

| 原文 | 出现次数 | 出现位置 | 共用 key |
|---|---|---|---|
| <code>加载中…</code> | 8 | `page-proxy.js`×1, `page-net.js`×5, `page-sub.js`×1, `page-history.js`×1 | `common.loading` |
| <code>正在连接…</code> | 5 | `page-net.js`×4, `onboarding.js`×1 | `common.connecting` |
| <code>重试</code> | 4 | `page-proxy.js`×1, `page-net.js`×2, `onboarding.js`×1 | `common.retry` |
| <code>刷新</code> | 4 | `page-proxy.js`×1, `page-net.js`×1, `page-sub.js`×1, `page-history.js`×1 | `common.refresh` |
| <code>端口</code> | 3 | `page-net.js`×1, `page-settings.js`×2 | `common.port` |
| <code>共</code> | 3 | `page-net.js`×2, `page-net.js`×1 | `net.connCount` |
| <code>未知错误</code> | 3 | `page-sub.js`×1, `page-history.js`×1, `onboarding.js`×1 | `common.unknownError` |
| <code>切换中…</code> | 2 | `page-proxy.js`×1, `page-sub.js`×1 | `common.switching` |
| <code>加载失败:</code> | 2 | `page-proxy.js`×1, `page-net.js`×1 | `common.loadFailedWith` |
| <code>切换失败:</code> | 2 | `page-proxy.js`×1, `page-settings.js`×1 | `common.switchFailed` |
| <code>还没配置路由器</code> | 2 | `page-proxy.js`×1, `page-sub.js`×1 | `common.noRouter` |
| <code>OCApp 未就绪</code> | 2 | `page-net.js`×1, `page-history.js`×1 | `error.appNotReady` |
| <code>刷新中…</code> | 2 | `page-net.js`×1, `page-sub.js`×1 | `pull.refreshing` |
| <code>条</code> | 2 | `page-net.js`×1, `page-net.js`×1 | `net.allShown` |
| <code>已用</code> | 2 | `page-sub.js`×1, `page-sub.js`×1 | `sub.used` |
| <code>：</code> | 2 | `page-sub.js`×1, `page-sub.js`×1 | `sub.usageFailed` |
| <code>编辑</code> | 2 | `page-sub.js`×1, `page-settings.js`×1 | `common.edit` |
| <code>删除</code> | 2 | `page-sub.js`×1, `page-settings.js`×1 | `common.delete` |
| <code>当前</code> | 2 | `page-sub.js`×1, `page-settings.js`×1 | `common.current` |
| <code>切换</code> | 2 | `page-sub.js`×1, `page-settings.js`×1 | `common.switch` |
| <code>LuCI → 服务 → OpenClash → 插件设置 → 外部控制</code> | 2 | `page-settings.js`×1, `onboarding.js`×1 | `common.secretPath` |
| <code>柔和</code> | 2 | `page-settings.js`×1, `page-settings.js`×1 | `settings.themeSoft` |
| <code>默认</code> | 2 | `page-settings.js`×1, `onboarding.js`×1 | `common.default` |
| <code>调用失败</code> | 2 | `page-history.js`×1, `app.js`×1 | `common.callFailed` |

跨文件重复 24 条，合并后少写 30 个 key。

## 需要判断的边界情况

### 1. HTML 里内嵌的中文（句子被标签切断）

`onboarding.js:158` 是最典型的一处：

```html
<p>在手机上管理路由器上的 <b>OpenClash</b>：切节点、看延迟、查连接、更新订阅。</p>
```

扫描器把它切成 3 段（`在手机上管理路由器上的` / `：切节点…` / `OpenClash`）。
`i18n.js` 的约定 2 明确写了「值是纯文本，不带 HTML，页面自己拼标签」，所以：

- **推荐**：整句一个 key，把标签当参数传 —— `t('onboarding.hero', '<b>OpenClash</b>')` → `"Manage your router's {0}: …"`。页面负责拼 `<b>`，语言包只放 `{0}`。
- 备选：拆 3 个 key（`onboarding.hero1/2/3`），但英文语序一变就得重排 key，不推荐。

同类还有 `page-settings.js:230`（`<code>服务</code> → <code>OpenClash</code> → …`）：
5 个 `<code>` 包着的词是 LuCI 菜单名，建议整句一个 key + 4 个 `{n}` 参数，
或者干脆保留中文菜单名不翻译（见下节「技术名词」）。

### 2. 动态生成的中文（字符串拼接）

`onboarding.js:149`：`'<div class="oc-step">第 ' + step + ' 步 / 共 3 步</div>'`

改成 `t('onboarding.stepN', step, 3)` → `'Step {0} of {1}'`。
上一节列了 62 条插值字符串（60 个 key）。注意 `page-net.js:590` 这种
`'连接已断开，' + attempts + '/3 秒后重连…'` —— 数字夹在中文中间，
英文必须写成 `Disconnected — reconnecting in {0}/3 s…`，不能照搬位置。

### 3. 纯标点片段（无法单独翻译）

`（`、`%）`、`；`、`：`、`。`、`条）`、`/3）`、`」，改完点保存` 这些是拼接的中间片段，
单独翻没有意义。清单里已把它们的 key 指向合并后的整句（标 `↳ 插值片段`），
实现时**不要**给它们建 key。

### 4. 复数（i18n.js 没有复数能力）

`{0} 个订阅`、`{0} 个配置`、`{0} 行`、`{0} 条连接`、`{0} 台路由器`、`{0} 个节点` ——
英文 1 是单数、2+ 是复数。三个选项：

1. 接受 `1 subscriptions`（最省事，很多 App 这么干）；
2. 改文案避开复数：`Subscriptions: {0}` / `Rows: {0}`；
3. 给 `i18n.js` 加复数规则（本期不建议，超出「提取清单」范围）。

**建议选 2**，改完文案既短又不用改基础设施。

### 5. 全角 / 半角标点

中文用 `：` `（` `）` `，` `…`，英文用 `: () , …`。既然标点跟着语言走，
这些标点必须写进语言包的值里，不能留在 JS 模板里。例：
`'用量查询失败' + '：' + err` → `t('sub.usageFailed', err)` = `'Usage query failed: {0}'`。

### 6. 技术名词（两种语言都不翻）

`LuCI`、`OpenClash`、`mihomo`、`sing-box`、`AdGuard Home`、`Dashboard Secret`、
`User-Agent`、`SSH`、`UCI`、`config_subscribe`、`9090`、`Top`、`API`、`JSON`。
这些在中文包里也保持原样，只调整周围的中文。

### 7. 语言名

`page-settings.js:164` 的 `简体中文` 不翻译 —— 语言选择器永远用目标语言自身书写
（`English` 同理）。这是唯一一条「中文但明确不翻」的 UI 文案。

### 8. 静态 HTML 里的中文

`index.html:6` 有 `<title>OC 面板</title>`。但 `app.js:574` 会执行
`document.title = t('app.title')`，所以运行时已被 `app.title` 覆盖，
**不需要**新 key；`index.html` 里那个只是无 JS 时的兜底，可保留中文。

### 9. 带符号 / emoji 的文案

`✓` `✗` `⚠` `❌` `↑` `↓` `■` `···` `…` 这些符号跟着文案走。
注意 `测速中 ···` 用的是三个中点 `···`，而别处用省略号 `…`，
翻译时建议统一成 `…`（英文 `Testing…`）。

### 10. title / placeholder 属性

`title="测全组延迟"`、`placeholder="搜索规则类型 / 载荷 / 目标代理"`、
`placeholder="路由器登录密码"` 等 7 处，要在模板里写成
`title="${t('proxy.testGroup')}"`，不能漏（它们不是 text node，纯肉眼 review 容易漏）。

### 11. confirm() 原生弹窗

`page-settings.js:417` `删除这台路由器的配置？`、`page-settings.js:630` `确定清除全部配置？`、
`page-sub.js:879` 的删除确认 —— 走的是原生 `confirm()`，
需要 `t()` 在调用时求值（不能提前缓存，否则切语言后还是旧语言）。

### 12. 日志级别标签 vs 日志级别 key

`page-net.js:32-35` 的 `信息 / 警告 / 错误 / 调试` 是**显示名**，
对应的 `info / warning / error / debug` 是 Clash 的协议值，不要一起翻。

## 不翻译清单（非中文标识符）

这些不含中文，扫描器不会命中，但实现时容易被误改，一并列出：

| 内容 | 出现位置 | 原因 |
|---|---|---|
| `oc_cfg_v1` `oc_lang` `oc_onboarded` | app.js / i18n.js / onboarding.js | localStorage key |
| `providerGroups` `providerConnections` `providerRules` `providerDelay` `providerSwitch` `providerCloseAll` `providerCloseOne` `providerVersion` `providerCapabilities` | app.js | 桥接命令名 |
| `listProfiles` `saveProfile` `deleteProfile` `setActive` `toggleFavorite` `getFailoverStatus` `setFailoverEnabled` `exportConfig` `importConfigFromText` | app.js | 桥接命令名 |
| `/proxies` `/connections` `/rules` `/delay` `/traffic` `/version` `/providers/capabilities` `/s` | app.js / page-*.js | Clash API 路径 |
| `data-act` `data-ps-*` `data-oc` `id="ps-*"` | 各 page | DOM 钩子，改了就断事件 |
| `state` `cfg` `ui` `logState` `ruleState` `trafficState` | 各 page | 变量名 |
| `/delay?timeout=5000&url=` | page-proxy.js | 查询串拼接 |
| CSS 类名 `card` `btn ghost` `hint` `empty` `spinner` `node` `sel` | 各 page + style.css | 样式钩子 |
| `style.css` 全部中文 | style.css | 注释（44 行） |
| 各文件中文注释 | 7 个 JS | 注释（483 行） |

## 工作量估算

| 文件 | 要翻译条数 | 插值条数 | 预计耗时 | 说明 |
|---|---|---|---|---|
| `page-proxy.js` | 27 | 5 | 1.5h | 小页面，先跑通模式 |
| `page-net.js` | 83 | 13 | 4.0h | 模板多，HTML 重写量大 |
| `page-sub.js` | 110 | 24 | 5.0h | 模板多，HTML 重写量大 |
| `page-settings.js` | 110 | 15 | 4.5h | 模板多，HTML 重写量大 |
| `page-history.js` | 33 | 5 | 1.5h | 以表格 / 图表标签为主 |
| `onboarding.js` | 34 | 2 | 1.8h | 文案集中在 3 个步骤页 |
| `app.js` | 9 | 1 | 0.5h | 全是 Error / toast，无 HTML |
| **合计（按文件相加）** | **406** | **65** | **18.8h（约 2.4 人日）** | 跨文件去重后 381 条 |

估算口径：每条 = 加 2 行语言包 + 改 1 处调用点 + 自检；
HTML 模板里的文案要额外处理属性插值和 `<b>` 切分，按 2 倍计。

## 建议的切分方式

**不要按优先级切**（P0/P1/P2 在同一个文件里交错，会反复改同一批文件，冲突多）。
**按文件切**，一个 agent 一个文件，天然不冲突：

| 批次 | 文件 | 条数 | 理由 |
|---|---|---|---|
| A1 | `page-proxy.js` + `app.js` | 36 | 小文件，先跑通模式（key 命名、t() 调用、属性插值） |
| A2 | `page-net.js` | 83 | 独立页面，模板量大 |
| A3 | `page-sub.js` | 110 | 最大，单独一个 agent |
| A4 | `page-settings.js` | 110 | 独立页面，含导入导出长文案 |
| A5 | `page-history.js` + `onboarding.js` | 67 | 两个中等文件，合并给一个 agent |
| | **合计** | **406** | 5 个 agent 并行，零文件冲突 |

前置（必须先做，否则 5 个 agent 会写出 5 种风格）：

1. 由主 agent 先把本清单的 key 一次性写进 `i18n.js` 的 zh-CN + en 两份（只加词，不改页面），
   跑 `i18n.js` 的 `missing('en')` 自测确认成对。
2. 定死两条规则：① 标点跟语言走（写进值里）；② 插值统一 `{0}`，禁止 `'a' + x + 'b'`。
3. 然后 5 个 agent 并行改页面，各自只碰自己的文件。

最后由一个 agent 做全局自检：`grep` 前端是否还有残留中文、跑 `missing('en')`、
切到 English 逐页截图对比。

