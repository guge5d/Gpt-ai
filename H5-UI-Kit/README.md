# H5 UI Kit

一个无框架依赖的 HTML / H5 元素与 UI 组件库。所有组件共用四套视觉体系：**Material / Liquid Glass / Flat / Depth**。

## 四套视觉体系

- **Material**：清晰层级、柔和投影、明确交互反馈。
- **Liquid Glass**：半透明材质、背景模糊、高光与通透层次。
- **Flat**：克制装饰、弱阴影、强调内容和色彩。
- **Depth**：内外阴影、立体表面、空间层级与按压反馈。

通过 `data-style="material|liquid|flat|depth"` 切换风格；`data-theme="dark"` 切换暗色主题。四种风格使用同一套 DOM 结构和 JS API。

## 组件覆盖

- **提示反馈**：Toast 通知（队列、自动关闭、悬停暂停、操作按钮）、Banner 页面提示、Tooltip、Alert。
- **浮动面板**：锚点 Popover / Floating Panel，支持上下左右定位、边界避让、点击外部关闭；独立 Floating Window 支持拖拽、缩放、最小化和最大化。
- **弹窗**：Modal、Alert Dialog、Confirm、Bottom Sheet。
- **侧边栏**：左侧 / 右侧 Sidebar / Drawer，可配置宽度。
- **动效**：fade-in、fade-up、scale-in、slide-left/right/up/down、pulse、shake、float、flip-in；另有滚动显现与 CSS 动效类。
- **原生元素**：表单、表格、媒体、语义元素、SVG、MathML 等 115 项元素目录。
- **扩展组件**：Alert、Chip、Tabs、Accordion、Pagination、Breadcrumbs、Stepper、Stat、Empty State、Meter、Field、Command、Rating 等。

## 弹层交互与无障碍

模态层统一管理焦点、焦点恢复、背景滚动锁定、Escape 关闭、遮罩关闭和嵌套层级；通知提供状态播报。动效遵循 `prefers-reduced-motion`。非模态 Popover 独立处理锚点定位、外部点击、Escape 与窗口滚动。

## 安装与使用

直接在页面中引入：

```html
<link rel="stylesheet" href="./src/styles.css">
<main data-style="liquid">
  <button id="open">打开弹窗</button>
  <button id="help">悬浮提示</button>
</main>
<script type="module">
  import { setStyle, setTheme, notify, modal, confirm, sidebar, bottomSheet,
           popover, floatingWindow, tooltip, banner, animate } from "./src/index.js";

  setStyle("liquid");
  setTheme("dark");
  notify("保存成功", { type: "success", title: "已完成" });
  modal({ title: "详情", content: "这是一个可复用弹窗。" });
  const answer = await confirm("确定继续吗？");
  sidebar({ title: "设置", content: "侧边栏内容", side: "right" });
  bottomSheet({ title: "更多操作", content: "底部抽屉内容" });
  popover(document.querySelector("#open"), "锚点浮窗");
  floatingWindow({ title: "可拖拽窗口", content: "窗口内容", width: 420, height: 280 });
  tooltip(document.querySelector("#help"), "辅助说明");
  banner("服务运行正常", { type: "success" });
  animate(document.querySelector("main"), "fade-up");
</script>
```

旧 API 名称保留为兼容别名：`toast → notify`、`dialog → modal`、`drawer → sidebar`。

## API 文件

- `src/index.js`：统一入口、主题、按钮交互与兼容别名。
- `src/overlays.js`：通知、Banner、Modal、Confirm、Sidebar、Bottom Sheet、Popover、可拖拽 Floating Window、Tooltip 与动画 API。
- `src/overlays.css`：四套风格的浮层、提示和动效样式。
- `demo/overlays.html` 与 `demo/overlays-demo.js`：交互式浮层与动画实验室及其独立脚本。
- `src/element-catalog.js`：115 项 HTML / SVG / MathML 元素目录。
- `demo/elements.html`：标准元素实验室。

## 开发检查

```sh
npm test
```

GitHub Actions 会检查入口、浮层模块、演示脚本语法，并运行元素目录与组件 API 测试。

## 版本

**0.5.0** · 统一浮层 API、通知队列、锚点浮窗、底部抽屉、焦点管理与动效预设。

> 当前项目已配置自动化测试；真实浏览器矩阵、屏幕阅读器与移动端手势仍需进一步实测。
