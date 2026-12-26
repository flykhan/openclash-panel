/* OC 面板 —— i18n 基础设施
 *
 * 设计约定（第二步批量翻译时沿用）：
 *   1. key 用点号命名空间（'nav.proxy'），永远不要用中文当 key —— 中文会改。
 *   2. 值是纯文本，不带 HTML。页面自己在模板里拼标签，别把 <b> 塞进语言包。
 *   3. 需要插值就写 {0} {1}，按位置传参：t('app.renderFailed', err.message)。
 *   4. 新增 key 时 zh-CN 和 en 必须成对出现，否则 missing('en') 会报错、
 *      测试脚本 /tmp/test-i18n.js 会红。
 *   5. 页面渲染里取翻译统一写 window.OCApp.t('...')，不要直接调 window.OCI18n
 *      （OCI18n 可能还没加载，OCApp 里那层有兜底）。
 *
 * 已知限制：本文件只提供「取词」能力，不做 DOM 扫描。页面上任何想要跟随语言
 * 切换的文本，都必须在 render() 里用 t() 生成 —— 切换语言靠 app.js 监听
 * 'oc:langchange' 后整页重绘，没有 data-i18n 自动替换机制。
 */
(function () {
  'use strict';

  // 语言包。key 用点号命名空间，别用中文当 key（中文会改）。
  const DICT = {
    'zh-CN': {
      // 底部导航
      'nav.proxy': '代理',
      'nav.net': '状态',
      'nav.history': '历史',
      'nav.sub': '订阅',
      'nav.settings': '设置',

      // 应用级
      'app.title': 'OC 面板',
      'app.pageNotLoaded': '页面模块未加载',
      'app.renderFailed': '渲染失败: {0}',
      'app.bindFailed': '绑定失败: {0}',

      // 通用动作 / 状态
      'common.refresh': '刷新',
      'common.save': '保存',
      'common.cancel': '取消',
      'common.confirm': '确定',
      'common.delete': '删除',
      'common.edit': '编辑',
      'common.loading': '加载中…',
      'common.retry': '重试',
      'common.empty': '暂无数据',
      'common.test': '测试',
      'common.timeoutOrFailed': '超时或请求失败',

      // 连接状态
      'status.connected': '已连接',
      'status.disconnected': '未连接',
      'status.notConfigured': '未配置',

      // 下拉刷新指示器（app.js 的 applyPullUi）
      'pull.idle': '下拉刷新',
      'pull.release': '松手刷新',
      'pull.refreshing': '刷新中…',
      'pull.done': '✓ 已刷新',

      // 设置页（第一步只翻语言卡片自己的标题）
      'settings.language': '语言',
    },

    'en': {
      // 底部导航
      'nav.proxy': 'Proxy',
      'nav.net': 'Status',
      'nav.history': 'History',
      'nav.sub': 'Subscriptions',
      'nav.settings': 'Settings',

      // 应用级
      'app.title': 'OC Panel',
      'app.pageNotLoaded': 'Page module not loaded',
      'app.renderFailed': 'Render failed: {0}',
      'app.bindFailed': 'Bind failed: {0}',

      // 通用动作 / 状态
      'common.refresh': 'Refresh',
      'common.save': 'Save',
      'common.cancel': 'Cancel',
      'common.confirm': 'OK',
      'common.delete': 'Delete',
      'common.edit': 'Edit',
      'common.loading': 'Loading…',
      'common.retry': 'Retry',
      'common.empty': 'No data',
      'common.test': 'Test',
      'common.timeoutOrFailed': 'Timed out or request failed',

      // 连接状态
      'status.connected': 'Connected',
      'status.disconnected': 'Disconnected',
      'status.notConfigured': 'Not configured',

      // 下拉刷新指示器
      'pull.idle': 'Pull to refresh',
      'pull.release': 'Release to refresh',
      'pull.refreshing': 'Refreshing…',
      'pull.done': '✓ Refreshed',

      // 设置页
      'settings.language': 'Language',
    },
  };

  let lang = 'zh-CN';

  /** 取当前语言 */
  function currentLang() { return lang; }

  /**
   * 设置语言。会持久化到 localStorage，并触发 window 上的 'oc:langchange' 事件。
   * 未知语言回落到 zh-CN。
   */
  function setLang(next) {
    if (!DICT[next]) next = 'zh-CN';
    lang = next;
    try { localStorage.setItem('oc_lang', lang); } catch (e) { /* 隐私模式可能写失败 */ }
    document.documentElement.setAttribute('lang', lang);
    window.dispatchEvent(new CustomEvent('oc:langchange', { detail: { lang: lang } }));
  }

  /** 初始化：从 localStorage 读，没有就读 navigator.language */
  function init() {
    let saved = null;
    try { saved = localStorage.getItem('oc_lang'); } catch (e) { /* ignore */ }
    if (saved && DICT[saved]) {
      lang = saved;
    } else {
      const nav = String(navigator.language || 'zh-CN').toLowerCase();
      // 只认中英两种。zh / zh-CN / zh-Hans / zh-Hant / zh-TW 一律归到 zh-CN，
      // 因为 zh-TW 用户看到简体中文也比看到英文强（本期没做繁体）。
      lang = nav.indexOf('zh') === 0 ? 'zh-CN' : 'en';
    }
    document.documentElement.setAttribute('lang', lang);
  }

  /**
   * 翻译。支持 {0} {1} 占位符。
   * 缺失的 key 返回 key 本身（方便发现漏译），并 console.warn 一次。
   */
  function t(key) {
    const pack = DICT[lang] || DICT['zh-CN'];
    let s = pack[key];
    if (s === undefined) {
      s = DICT['zh-CN'][key];
      if (s === undefined) {
        s = key;
        // 只警告一次，避免列表页每个 cell 都刷一条
        if (!t.warned[key]) {
          t.warned[key] = true;
          console.warn('[OC-i18n] 缺少翻译: ' + key + '（当前语言 ' + lang + '）');
        }
      }
    }
    const args = Array.prototype.slice.call(arguments, 1);
    return String(s).replace(/\{(\d+)\}/g, function (m, i) {
      return args[i] !== undefined ? String(args[i]) : m;
    });
  }
  t.warned = {};

  /** 判断某个 key 在当前语言下有没有翻译（给测试用） */
  function has(key) {
    return (DICT[lang] || {})[key] !== undefined;
  }

  /** 列出某语言缺失的 key（相对 zh-CN） */
  function missing(target) {
    const base = Object.keys(DICT['zh-CN']);
    const pack = DICT[target] || {};
    return base.filter(function (k) { return pack[k] === undefined; });
  }

  /** 某个语言包里有几个 key（给测试 / 报告用） */
  function count(target) {
    return Object.keys(DICT[target] || {}).length;
  }

  init();

  window.OCI18n = {
    t: t, setLang: setLang, currentLang: currentLang,
    has: has, missing: missing, count: count,
    supported: Object.keys(DICT),
  };
})();
